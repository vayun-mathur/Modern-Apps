impl Reference {
    /// Content scores + skewed relative-position dot product (`shaders/rel_pos_skew.comp`).
    fn rel_pos_skew(&mut self, p: &Push) -> Result<(), String> {
        let heads = p.out_c;
        let t_q = p.out_h;
        let t_kv = p.out_w;
        let pos_dim = p.kh;
        let pe_len = p.kw;
        for h in 0..heads {
            let head_base = h * pos_dim;
            for q in 0..t_q {
                for k in 0..t_kv {
                    let p_idx = (t_q - 1 - q) + k;
                    let mut pos_dot = 0.0f32;
                    for d in 0..pos_dim {
                        let qp = self.load(p.in1, (head_base + d) * t_q + q)?;
                        let pe = self.weight(p.weight, (head_base + d) * pe_len + p_idx)?;
                        pos_dot += qp * pe;
                    }
                    let idx = nchw(p, h, q, k);
                    let content = self.load(p.in0, idx)?;
                    self.store(p.out, idx, content + pos_dot)?;
                }
            }
        }
        Ok(())
    }

    /// Zipformer `PoolingModule` causal running average (`shaders/causal_cum_avg.comp`).
    fn causal_cum_avg(&mut self, p: &Push) -> Result<(), String> {
        let lo = self.load(p.res, 0)?;
        let hi = self.load(p.res, 1)?;
        let len_prev = lo + (super::CAUSAL_LEN_LANE as f32) * hi;
        for c in 0..p.out_c {
            let mut running = self.load(p.in1, c)? * len_prev;
            let row = c * p.out_w;
            for t in 0..p.out_w {
                running += self.load(p.in0, row + t)?;
                let avg = running / (len_prev + (t + 1) as f32);
                self.store(p.out, row + t, avg)?;
            }
        }
        Ok(())
    }

    /// Zipformer `SimpleDownsample` (`shaders/simple_downsample.comp`).
    fn simple_downsample(&mut self, p: &Push) -> Result<(), String> {
        let factor = p.kw;
        let channels = p.out_c;
        let t_in = p.in_w;
        let t_out = p.out_w;
        for to in 0..t_out {
            let t_base = to * factor;
            let mut scores = [0.0f32; super::MAX_DOWNSAMPLE_FACTOR as usize];
            for r in 0..factor {
                let mut acc = 0.0f32;
                let col = t_base + r;
                for c in 0..channels {
                    acc += self.load(p.in0, c * t_in + col)? * self.weight(p.weight, c)?;
                }
                scores[r as usize] = acc;
            }
            let peak = scores[..factor as usize].iter().copied().fold(f32::NEG_INFINITY, f32::max);
            let mut sum = 0.0f32;
            for s in scores.iter_mut().take(factor as usize) {
                *s = (*s - peak).exp();
                sum += *s;
            }
            let inv = 1.0 / sum;
            for s in scores.iter_mut().take(factor as usize) {
                *s *= inv;
            }
            for c in 0..channels {
                let mut out_v = 0.0f32;
                let row = c * t_in + t_base;
                for r in 0..factor {
                    out_v += scores[r as usize] * self.load(p.in0, row + r)?;
                }
                self.store(p.out, c * t_out + to, out_v)?;
            }
        }
        Ok(())
    }

    /// Zipformer `SimpleUpsample` (`shaders/simple_upsample.comp`).
    fn simple_upsample(&mut self, p: &Push) -> Result<(), String> {
        let factor = p.kw;
        for c in 0..p.out_c {
            for t_out in 0..p.out_w {
                let t_in = t_out / factor;
                let r = t_out % factor;
                let v = self.load(p.in0, c * p.in_w + t_in)?
                    + self.weight(p.weight, r * p.out_c + c)?;
                self.store(p.out, c * p.out_w + t_out, v)?;
            }
        }
        Ok(())
    }

    /// Transpose `(H, W)` per channel (`shaders/transpose_hw.comp`).
    fn transpose_hw(&mut self, p: &Push) -> Result<(), String> {
        for c in 0..p.out_c {
            for y in 0..p.out_h {
                for x in 0..p.out_w {
                    let v = self.load(p.in0, (c * p.in_h + x) * p.in_w + y)?;
                    self.store(p.out, nchw(p, c, y, x), v)?;
                }
            }
        }
        Ok(())
    }

    /// Width slice (`shaders/slice_positions.comp`).
    fn slice_positions(&mut self, p: &Push) -> Result<(), String> {
        for c in 0..p.out_c {
            for y in 0..p.out_h {
                for x in 0..p.out_w {
                    let v = self.load(p.in0, (c * p.in_h + y) * p.in_w + (p.pad_l + x))?;
                    self.store(p.out, nchw(p, c, y, x), v)?;
                }
            }
        }
        Ok(())
    }

    /// Width concatenation (`shaders/concat_w.comp`).
    fn concat_w(&mut self, p: &Push) -> Result<(), String> {
        let w0 = p.kh;
        let w1 = p.kw;
        for c in 0..p.out_c {
            for y in 0..p.out_h {
                let row = c * p.out_h + y;
                for x in 0..w0 {
                    let v = self.load(p.in0, row * w0 + x)?;
                    self.store(p.out, nchw(p, c, y, x), v)?;
                }
                for x in 0..w1 {
                    let v = self.load(p.in1, row * w1 + x)?;
                    self.store(p.out, nchw(p, c, y, w0 + x), v)?;
                }
            }
        }
        Ok(())
    }
}
