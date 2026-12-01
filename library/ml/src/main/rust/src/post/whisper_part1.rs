#[cfg(test)]
#[path = "whisper_check_tests.rs"]
mod whisper_check_tests;

#[cfg(test)]
mod tests {
    use super::*;

    /// The real ids, from `generation_config.json`, so the fixtures below are the shipping prompt.
    const SOT: u32 = 50_258;
    const EOT: u32 = 50_257;
    const TRANSCRIBE: u32 = 50_359;
    const NO_TIMESTAMPS: u32 = 50_363;
    const EN: u32 = 50_259;
    const FR: u32 = 50_265;

    fn config() -> Decoding {
        Decoding {
            start_of_transcript: SOT,
            end_of_text: EOT,
            transcribe: TRANSCRIBE,
            no_timestamps: NO_TIMESTAMPS,
            max_length: 448,
            languages: vec![EN, FR],
            // 220 is the leading space and 50257 the end of text, which is `begin_suppress_tokens`.
            suppress: vec![1, 2, 7],
            suppress_at_begin: vec![220, EOT],
        }
    }

    /// Records what the loop asked for, and answers with a scripted sequence of tokens.
    struct Scripted {
        /// One winning token per *generated* position; the prompt's three discarded steps are not
        /// scripted, because their logits are never read.
        script: Vec<u32>,
        /// Every `(token, step)` the decoder saw, in order.
        steps: Vec<(u32, usize)>,
        /// The mel the encoder was given, so a test can assert it ran exactly once.
        encoded: usize,
        /// Scores for the language tokens at step 0, so detection can be steered.
        language_scores: Vec<(u32, f32)>,
        vocabulary: usize,
    }

    impl Nets for Scripted {
        fn encode(&mut self, mel: &[f32]) -> Result<(), String> {
            assert_eq!(mel.len(), 80 * 3000, "the mel window is a fixed size");
            self.encoded += 1;
            Ok(())
        }

        fn decode_step(&mut self, token: u32, step: usize) -> Result<Vec<f32>, String> {
            self.steps.push((token, step));
            let mut logits = vec![0.0f32; self.vocabulary];
            if step == 0 {
                for &(id, score) in &self.language_scores {
                    logits[id as usize] = score;
                }
                return Ok(logits);
            }
            // Positions 1 and 2 are prompt steps whose logits are discarded; position 3 predicts
            // the first transcript token, and position `3 + n` the token after the nth.
            let wanted = step.saturating_sub(PROMPT_TOKENS - 1);
            let token = self.script.get(wanted).copied().unwrap_or(EOT);
            logits[token as usize] = 1.0;
            Ok(logits)
        }
    }

    fn scripted(script: &[u32]) -> Scripted {
        Scripted {
            script: script.to_vec(),
            steps: Vec::new(),
            encoded: 0,
            // English wins unless a test says otherwise.
            language_scores: vec![(EN, 2.0), (FR, 1.0)],
            vocabulary: 51_865,
        }
    }

    fn mel() -> Vec<f32> {
        vec![0.25; 80 * 3000]
    }

    #[test]
    fn the_prompt_is_four_tokens_ending_in_no_timestamps() {
        // The trap this module exists to document. `<|notimestamps|>` last, at position 3, is what
        // keeps the output plain text; dropping it produces `<|0.00|>`-style output that still
        // decodes and still reads like a transcript.
        let mut nets = scripted(&[100, EOT]);
        let out = transcribe(&mut nets, &config(), &mel(), None).expect("transcribes");
        assert_eq!(out, vec![100]);
        let prompt: Vec<(u32, usize)> = nets.steps.iter().take(PROMPT_TOKENS).copied().collect();
        assert_eq!(
            prompt,
            vec![(SOT, 0), (EN, 1), (TRANSCRIBE, 2), (NO_TIMESTAMPS, 3)],
            "{:?}",
            nets.steps
        );
    }

    #[test]
    fn the_language_is_detected_from_step_zero_and_needs_no_extra_pass() {
        // With only `<|startoftranscript|>` fed, the highest-scoring language token is the answer.
        // Step 0 runs either way, so detection is free.
        let mut nets = scripted(&[EOT]);
        nets.language_scores = vec![(EN, 0.5), (FR, 3.0)];
        transcribe(&mut nets, &config(), &mel(), None).expect("transcribes");
        assert_eq!(nets.steps[1], (FR, 1));
        // One encoder run, and the language was fed exactly once: detection cost no extra pass.
        assert_eq!(nets.encoded, 1);
        let languages =
            nets.steps.iter().filter(|(token, _)| config().languages.contains(token)).count();
        assert_eq!(languages, 1, "{:?}", nets.steps);
    }

    #[test]
    fn a_named_language_wins_over_the_scores() {
        // An explicit code beats detection, and the detection logits are simply ignored — which is
        // why step 0 still runs.
        let mut nets = scripted(&[EOT]);
        nets.language_scores = vec![(EN, 9.0), (FR, 0.0)];
        transcribe(&mut nets, &config(), &mel(), Some(FR)).expect("transcribes");
        assert_eq!(nets.steps[1], (FR, 1));
    }

    #[test]
    fn a_language_token_the_model_does_not_have_is_refused() {
        // The caller resolves a code to a token, so a wrong table there would otherwise feed a text
        // id into the prompt and produce confident nonsense.
        let mut nets = scripted(&[EOT]);
        let error = transcribe(&mut nets, &config(), &mel(), Some(42)).expect_err("a text id");
        assert!(error.contains("language tokens"), "{error}");
        assert_eq!(nets.encoded, 0, "the encoder ran before the check");
    }

    #[test]
    fn each_step_feeds_the_previous_token_back_after_the_prompt() {
        // Greedy decoding is a chain, and the step numbering continues from the prompt: the first
        // generated token is fed at position 4, not at 0.
        let mut nets = scripted(&[100, 101, 102, EOT]);
        let out = transcribe(&mut nets, &config(), &mel(), Some(EN)).expect("transcribes");
        assert_eq!(out, vec![100, 101, 102]);
        assert_eq!(
            nets.steps,
            vec![
                (SOT, 0),
                (EN, 1),
                (TRANSCRIBE, 2),
                (NO_TIMESTAMPS, 3),
                (100, 4),
                (101, 5),
                (102, 6),
            ]
        );
    }

    #[test]
    fn end_of_text_ends_the_loop_and_is_not_emitted() {
        let mut nets = scripted(&[100, 101, EOT, 102]);
        let out = transcribe(&mut nets, &config(), &mel(), Some(EN)).expect("transcribes");
        assert_eq!(out, vec![100, 101]);
        // Four prompt steps plus two generated ones: the step that would have fed `EOT` never ran.
        assert_eq!(nets.steps.len(), PROMPT_TOKENS + 2);
    }

    #[test]
    fn end_of_text_at_the_first_position_is_suppressed() {
        // `begin_suppress_tokens` is `[220, 50257]`, so a window with speech in it cannot come back
        // empty because the model was unsure. Without it this returns nothing.
        let mut nets = scripted(&[EOT]);
        // Make `EOT` the strongest and 100 the runner-up at the first position only.
        nets.script = vec![EOT];
        let mut config = config();
        config.suppress_at_begin = vec![220, EOT];
        let out = transcribe(&mut nets, &config, &mel(), Some(EN)).expect("transcribes");
        // Suppressed, so the loop picks *something* rather than stopping immediately.
        assert!(!out.is_empty(), "the first position returned nothing");
        assert_ne!(out[0], EOT);
        // And a leading space is suppressed there too.
        assert_ne!(out[0], 220);
    }

    #[test]
    fn a_suppressed_id_is_never_emitted_at_any_position() {
        let mut config = config();
        config.suppress = vec![100];
        let mut nets = scripted(&[100, 100, EOT]);
        let out = transcribe(&mut nets, &config, &mel(), Some(EN)).expect("transcribes");
        assert!(!out.contains(&100), "{out:?}");
    }

    #[test]
    fn a_decoder_that_never_stops_is_capped() {
        // Greedy decoding can loop forever by repeating itself, and the position table is only 448
        // deep, so the loop stops rather than running past it.
        let mut nets = scripted(&vec![100u32; MAX_NEW_TOKENS + 50]);
        let out = transcribe(&mut nets, &config(), &mel(), Some(EN)).expect("transcribes");
        assert_eq!(out.len(), MAX_NEW_TOKENS);
        // And it did not run a step for a token it had no room to predict from.
        assert_eq!(nets.steps.len(), PROMPT_TOKENS + MAX_NEW_TOKENS - 1);
        // The last step is at position `3 + 223`, comfortably inside the 448-entry table.
        assert!(nets.steps.last().expect("a step").1 < 448);
    }

    #[test]
    fn a_short_max_length_caps_the_loop_before_the_token_budget_does() {
        // `max_length` is the position table, and the prompt spends four of it. A configuration that
        // shrank it must shorten the transcript rather than overrun the table.
        let mut config = config();
        config.max_length = PROMPT_TOKENS + 3;
        assert_eq!(config.budget(), 3);
        let mut nets = scripted(&[100u32; 50]);
        let out = transcribe(&mut nets, &config, &mel(), Some(EN)).expect("transcribes");
        assert_eq!(out.len(), 3);
    }

    #[test]
    fn a_configuration_outside_the_vocabulary_is_refused() {
        let vocabulary = 51_865;
        config().check(vocabulary).expect("the real ids are in range");

        let mut wrong = config();
        wrong.no_timestamps = vocabulary;
        let error = wrong.check(vocabulary).expect_err("past the vocabulary");
        assert!(error.contains("no_timestamps"), "{error}");

        let mut wrong = config();
        wrong.languages.clear();
        let error = wrong.check(vocabulary).expect_err("no languages");
        assert!(error.contains("language tokens"), "{error}");

        let mut wrong = config();
        wrong.max_length = PROMPT_TOKENS;
        let error = wrong.check(vocabulary).expect_err("no room");
        assert!(error.contains("max_length"), "{error}");
    }

    #[test]
    fn argmax_takes_the_lowest_index_of_a_tie_and_skips_nan() {
        assert_eq!(argmax(&[1.0, 3.0, 3.0, 2.0], &[], &[]), Some(1));
        assert_eq!(argmax(&[f32::NAN, 1.0], &[], &[]), Some(1));
        assert_eq!(argmax(&[f32::NAN], &[], &[]), None);
        assert_eq!(argmax(&[], &[], &[]), None);
        // Negative logits are normal — a softmax was never taken.
        assert_eq!(argmax(&[-5.0, -1.0, -9.0], &[], &[]), Some(1));
        // Suppression applies before the comparison, not after.
        assert_eq!(argmax(&[1.0, 9.0, 2.0], &[1], &[]), Some(2));
        assert_eq!(argmax(&[1.0, 9.0, 2.0], &[], &[1, 2]), Some(0));
    }

    #[test]
    fn language_detection_ignores_every_non_language_logit() {
        // A text token will always outscore a language token on a real window, so scoring the
        // language ids against *each other* is the whole of the method.
        let mut logits = vec![0.0f32; 51_865];
        logits[100] = 99.0;
        logits[EN as usize] = 1.0;
        logits[FR as usize] = 2.0;
        assert_eq!(best_of(&logits, &[EN, FR]), Some(FR));
        // An id past the end is skipped rather than panicking.
        assert_eq!(best_of(&logits, &[EN, 99_999]), Some(EN));
        assert_eq!(best_of(&logits, &[]), None);
    }
}
