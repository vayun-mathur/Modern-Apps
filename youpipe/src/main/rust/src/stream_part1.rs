/// Likes come from the accessibility label ("like this video along with 1,234,567 other people"),
/// because the visible label is abbreviated.
fn extract_likes_from_primary(primary: &Value) -> i64 {
    for button in primary
        .obj("videoActions")
        .obj("menuRenderer")
        .arr("topLevelButtons")
    {
        let view_model = button
            .obj("segmentedLikeDislikeButtonViewModel")
            .obj("likeButtonViewModel")
            .obj("likeButtonViewModel")
            .obj("toggleButtonViewModel")
            .obj("toggleButtonViewModel")
            .obj("defaultButtonViewModel")
            .obj("buttonViewModel");
        if let Some(text) = view_model.str("accessibilityText") {
            let count = parse_view_count(text);
            if count >= 0 {
                return count;
            }
        }
    }
    -1
}

/// Extracts caption tracks from `captions.playerCaptionsTracklistRenderer.captionTracks`,
/// normalizing relative `baseUrl` values and stripping preexisting `fmt`/`tlang` params to match
/// PipePipeExtractor.
fn extract_subtitles(player_response: &Value) -> Vec<SubtitleTrack> {
    let tracks = player_response
        .obj("captions")
        .obj("playerCaptionsTracklistRenderer")
        .arr("captionTracks");
    let mut out = Vec::with_capacity(tracks.len());
    for track in tracks {
        let Some(language_code) = track.str("languageCode").filter(|s| !s.is_empty()) else {
            continue;
        };
        let Some(base_url) = track.str("baseUrl").filter(|s| !s.is_empty()) else {
            continue;
        };
        let vss_id = track.str("vssId").unwrap_or("");
        let auto_generated =
            vss_id.starts_with("a.") || track.str("kind") == Some("asr");
        let absolute = if base_url.starts_with('/') {
            format!("https://www.youtube.com{base_url}")
        } else {
            base_url.to_string()
        };
        let cleaned = strip_query_param(&strip_query_param(&absolute, "fmt"), "tlang");
        let separator = if cleaned.contains('?') { '&' } else { '?' };
        let url = format!("{cleaned}{separator}fmt=ttml");
        let name = text_from_object(track.obj("name")).filter(|s| !s.is_empty());
        out.push(SubtitleTrack {
            url,
            language_code: language_code.to_string(),
            name,
            auto_generated,
        });
    }
    out
}

fn strip_query_param(url: &str, name: &str) -> String {
    let Some((base, query)) = url.split_once('?') else {
        return url.to_string();
    };
    let kept: Vec<&str> = query
        .split('&')
        .filter(|part| {
            let key = part.split_once('=').map_or(*part, |(k, _)| k);
            key != name
        })
        .collect();
    if kept.is_empty() {
        base.to_string()
    } else {
        format!("{base}?{}", kept.join("&"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn playability_ok_and_missing_status_both_pass() {
        assert!(check_playability(&json!({"playabilityStatus": {"status": "OK"}})).is_ok());
        // A missing status must not be an error — upstream tolerates it.
        assert!(check_playability(&json!({})).is_ok());
    }

    #[test]
    fn playability_failures_map_to_specific_messages() {
        let cases = [
            ("LOGIN_REQUIRED", "This video is private", "private"),
            ("LOGIN_REQUIRED", "Sign in to confirm you're not a bot", "blocking anonymous"),
            ("UNPLAYABLE", "requires Music Premium", "Music Premium"),
            ("UNPLAYABLE", "not available in your country", "country"),
            ("ERROR", "This account has been terminated", "terminated"),
        ];
        for (status, reason, expected) in cases {
            let response = json!({"playabilityStatus": {"status": status, "reason": reason}});
            let err = check_playability(&response).unwrap_err().to_string();
            assert!(err.contains(expected), "for {reason:?} got {err:?}");
        }
    }

    #[test]
    fn codec_extraction() {
        assert_eq!(
            codec_from_mime(r#"video/mp4; codecs="avc1.64001F""#).as_deref(),
            Some("avc1.64001F")
        );
        assert_eq!(codec_from_mime("audio/webm").as_deref(), None);
    }

    #[test]
    fn signature_cipher_is_split_correctly() {
        let cipher = "s=SIGVALUE&sp=sig&url=https%3A%2F%2Fexample.com%2Fvideoplayback%3Fitag%3D18";
        let params = parse_query(cipher);
        let url = params.iter().find(|(k, _)| k == "url").unwrap();
        assert_eq!(url.1, "https://example.com/videoplayback?itag=18");
        assert_eq!(params.iter().find(|(k, _)| k == "sp").unwrap().1, "sig");
    }

    #[test]
    fn audio_sample_rate_arrives_as_a_string() {
        let format = json!({
            "itag": 140,
            "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
            "bitrate": 130000,
            "audioSampleRate": "44100",
            "audioChannels": 2
        });
        let stream = audio_stream(&format, "https://x".into());
        assert_eq!(stream.sample_rate, 44100);
        assert_eq!(stream.channels, 2);
        assert_eq!(stream.codec.as_deref(), Some("mp4a.40.2"));
    }

    #[test]
    fn audio_channels_default_to_two_when_absent() {
        let format = json!({ "itag": 251, "mimeType": "audio/webm" });
        assert_eq!(audio_stream(&format, "u".into()).channels, 2);
    }

    #[test]
    fn a_format_with_no_url_or_cipher_is_skipped_not_an_error() {
        struct Never;
        impl HttpClient for Never {
            fn execute(&self, _: Request<'_>) -> Result<crate::http::Response> {
                panic!("must not perform a request for a URL-less format");
            }
        }
        // The SABR-only shape: adaptive formats with neither url nor signatureCipher.
        let format = json!({ "itag": 313, "mimeType": "video/webm" });
        assert!(matches!(build_url(&Never, "p", &format), Ok(None)));
    }

    #[test]
    fn missing_ranges_are_zero_not_a_failure() {
        // Progressive itag 18 has no initRange/indexRange.
        let format = json!({ "itag": 18, "mimeType": "video/mp4", "width": 640, "height": 360 });
        let stream = video_stream(&format, "u".into(), false);
        assert_eq!(stream.init_start, 0);
        assert_eq!(stream.index_end, 0);
        assert_eq!(stream.width, 640);
    }

    #[test]
    fn extracts_captions_with_relative_url_and_auto_detection() {
        let response = json!({
            "captions": {
                "playerCaptionsTracklistRenderer": {
                    "captionTracks": [
                        {
                            "languageCode": "en",
                            "vssId": ".en",
                            "baseUrl": "/api/timedtext?v=abc&fmt=srv3&tlang=fr",
                            "name": { "simpleText": "English" }
                        },
                        {
                            "languageCode": "es",
                            "vssId": "a.es",
                            "kind": "asr",
                            "baseUrl": "https://www.youtube.com/api/timedtext?v=abc&lang=es",
                            "name": { "runs": [{ "text": "Spanish (auto-generated)" }] }
                        },
                        {
                            "languageCode": "",
                            "baseUrl": "https://www.youtube.com/api/timedtext?v=abc"
                        }
                    ]
                }
            }
        });
        let subs = extract_subtitles(&response);
        assert_eq!(subs.len(), 2);
        assert_eq!(subs[0].language_code, "en");
        assert!(!subs[0].auto_generated);
        assert_eq!(subs[0].name.as_deref(), Some("English"));
        assert_eq!(subs[0].url, "https://www.youtube.com/api/timedtext?v=abc&fmt=ttml");
        assert_eq!(subs[1].language_code, "es");
        assert!(subs[1].auto_generated);
        assert_eq!(subs[1].name.as_deref(), Some("Spanish (auto-generated)"));
        assert_eq!(subs[1].url, "https://www.youtube.com/api/timedtext?v=abc&lang=es&fmt=ttml");
    }
}
