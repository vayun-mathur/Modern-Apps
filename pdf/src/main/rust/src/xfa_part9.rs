// Bounded FormCalc recursive-descent parser & builtins.

struct FcParser<'a> {
    tokens: Vec<FcToken>,
    pos: usize,
    steps: usize,
    depth: usize,
    env: &'a FcEnv,
    scope_prefix: &'a str,
}

impl<'a> FcParser<'a> {
    fn peek(&self) -> &FcToken {
        self.tokens.get(self.pos).unwrap_or(&FcToken::Eof)
    }

    fn bump(&mut self) -> FcToken {
        let tok = self.peek().clone();
        if self.pos < self.tokens.len() {
            self.pos += 1;
        }
        tok
    }

    fn tick(&mut self) -> Option<()> {
        self.steps += 1;
        if self.steps > MAX_FORMCALC_STEPS || self.depth > MAX_FORMCALC_DEPTH {
            None
        } else {
            Some(())
        }
    }

    fn eval_script(&mut self) -> Option<FcVal> {
        // Handle optional leading `this.rawValue = <expr>` or `$ = <expr>` assignment.
        let save = self.pos;
        let mut saw_assign = false;
        while !matches!(self.peek(), FcToken::Eof | FcToken::Semi | FcToken::LParen) {
            if matches!(self.peek(), FcToken::Assign) {
                self.bump();
                saw_assign = true;
                break;
            }
            self.bump();
        }
        if !saw_assign {
            self.pos = save;
        }
        let mut last = None;
        while !matches!(self.peek(), FcToken::Eof) {
            self.tick()?;
            if matches!(self.peek(), FcToken::Semi) {
                self.bump();
                continue;
            }
            last = Some(self.parse_expr()?);
            if matches!(self.peek(), FcToken::Semi) {
                self.bump();
            } else {
                break;
            }
        }
        last
    }

    fn parse_expr(&mut self) -> Option<FcVal> {
        self.tick()?;
        if let FcToken::Ident(kw) = self.peek() {
            if kw.eq_ignore_ascii_case("if") {
                return self.parse_if();
            }
        }
        self.parse_cmp()
    }

    fn parse_if(&mut self) -> Option<FcVal> {
        self.bump(); // `if`
        self.depth += 1;
        let cond = self.parse_cmp()?;
        if matches!(self.peek(), FcToken::Ident(k) if k.eq_ignore_ascii_case("then")) {
            self.bump();
        }
        let then_val = self.parse_expr()?;
        let else_val = if matches!(self.peek(), FcToken::Ident(k) if k.eq_ignore_ascii_case("else"))
        {
            self.bump();
            self.parse_expr()?
        } else {
            FcVal::Num(0.0)
        };
        if matches!(self.peek(), FcToken::Ident(k) if k.eq_ignore_ascii_case("endif")) {
            self.bump();
        }
        self.depth -= 1;
        Some(if cond.as_f64() != 0.0 { then_val } else { else_val })
    }

    fn parse_cmp(&mut self) -> Option<FcVal> {
        let mut lhs = self.parse_add()?;
        loop {
            self.tick()?;
            let op = match self.peek() {
                FcToken::Eq => 0,
                FcToken::Ne => 1,
                FcToken::Lt => 2,
                FcToken::Le => 3,
                FcToken::Gt => 4,
                FcToken::Ge => 5,
                FcToken::Ident(k) if k.eq_ignore_ascii_case("eq") => 0,
                FcToken::Ident(k) if k.eq_ignore_ascii_case("ne") => 1,
                FcToken::Ident(k) if k.eq_ignore_ascii_case("lt") => 2,
                FcToken::Ident(k) if k.eq_ignore_ascii_case("le") => 3,
                FcToken::Ident(k) if k.eq_ignore_ascii_case("gt") => 4,
                FcToken::Ident(k) if k.eq_ignore_ascii_case("ge") => 5,
                _ => break,
            };
            self.bump();
            let rhs = self.parse_add()?;
            let (a, b) = (lhs.as_f64(), rhs.as_f64());
            let res = match op {
                0 => (a - b).abs() < 1e-9,
                1 => (a - b).abs() >= 1e-9,
                2 => a < b,
                3 => a <= b,
                4 => a > b,
                _ => a >= b,
            };
            lhs = FcVal::Num(if res { 1.0 } else { 0.0 });
        }
        Some(lhs)
    }

    fn parse_add(&mut self) -> Option<FcVal> {
        let mut lhs = self.parse_mul()?;
        loop {
            self.tick()?;
            match self.peek() {
                FcToken::Plus => {
                    self.bump();
                    let rhs = self.parse_mul()?;
                    lhs = FcVal::Num(lhs.as_f64() + rhs.as_f64());
                }
                FcToken::Minus => {
                    self.bump();
                    let rhs = self.parse_mul()?;
                    lhs = FcVal::Num(lhs.as_f64() - rhs.as_f64());
                }
                _ => break,
            }
        }
        Some(lhs)
    }

    fn parse_mul(&mut self) -> Option<FcVal> {
        let mut lhs = self.parse_unary()?;
        loop {
            self.tick()?;
            match self.peek() {
                FcToken::Star => {
                    self.bump();
                    let rhs = self.parse_unary()?;
                    lhs = FcVal::Num(lhs.as_f64() * rhs.as_f64());
                }
                FcToken::Slash => {
                    self.bump();
                    let rhs = self.parse_unary()?;
                    let d = rhs.as_f64();
                    lhs = FcVal::Num(if d.abs() < 1e-12 { 0.0 } else { lhs.as_f64() / d });
                }
                _ => break,
            }
        }
        Some(lhs)
    }

    fn parse_unary(&mut self) -> Option<FcVal> {
        self.tick()?;
        match self.peek() {
            FcToken::Plus => {
                self.bump();
                self.depth += 1;
                let v = self.parse_unary()?;
                self.depth -= 1;
                Some(FcVal::Num(v.as_f64()))
            }
            FcToken::Minus => {
                self.bump();
                self.depth += 1;
                let v = self.parse_unary()?;
                self.depth -= 1;
                Some(FcVal::Num(-v.as_f64()))
            }
            _ => self.parse_primary(),
        }
    }

    fn parse_primary(&mut self) -> Option<FcVal> {
        self.tick()?;
        match self.bump() {
            FcToken::Number(n) => Some(FcVal::Num(n)),
            FcToken::Str(s) => Some(FcVal::Str(s)),
            FcToken::LParen => {
                self.depth += 1;
                let v = self.parse_expr()?;
                self.depth -= 1;
                if matches!(self.peek(), FcToken::RParen) {
                    self.bump();
                }
                Some(v)
            }
            FcToken::Ident(name) => {
                if matches!(self.peek(), FcToken::LParen) {
                    self.parse_call(&name)
                } else {
                    self.parse_som_ref(name)
                }
            }
            _ => Some(FcVal::Num(0.0)),
        }
    }

    fn parse_som_ref(&mut self, first: String) -> Option<FcVal> {
        let mut path = Vec::new();
        let mut cur_name = first;
        loop {
            let mut idx = Some(0usize);
            if matches!(self.peek(), FcToken::LBracket) {
                self.bump();
                match self.peek() {
                    FcToken::Star => {
                        self.bump();
                        idx = None;
                    }
                    FcToken::Number(n) => {
                        idx = Some((*n).max(0.0) as usize);
                        self.bump();
                    }
                    _ => {}
                }
                if matches!(self.peek(), FcToken::RBracket) {
                    self.bump();
                }
            }
            path.push((cur_name, idx));
            if matches!(self.peek(), FcToken::Dot) {
                self.bump();
                if matches!(self.peek(), FcToken::Dot) {
                    self.bump();
                }
                if let FcToken::Ident(next_name) = self.peek().clone() {
                    self.bump();
                    cur_name = next_name;
                    continue;
                }
            }
            break;
        }
        Some(self.env.resolve(&path, self.scope_prefix))
    }

    fn parse_call(&mut self, name: &str) -> Option<FcVal> {
        self.bump(); // `(`
        self.depth += 1;
        let mut args = Vec::new();
        while !matches!(self.peek(), FcToken::RParen | FcToken::Eof) {
            self.tick()?;
            args.push(self.parse_expr()?);
            if matches!(self.peek(), FcToken::Comma) {
                self.bump();
            } else {
                break;
            }
        }
        if matches!(self.peek(), FcToken::RParen) {
            self.bump();
        }
        self.depth -= 1;
        Some(eval_fc_builtin(name, &args))
    }
}

fn eval_fc_builtin(name: &str, args: &[FcVal]) -> FcVal {
    let mut nums = Vec::new();
    for a in args {
        a.flatten_nums(&mut nums);
    }
    match name.to_ascii_lowercase().as_str() {
        "sum" => FcVal::Num(nums.iter().copied().sum()),
        "avg" => {
            if nums.is_empty() {
                FcVal::Num(0.0)
            } else {
                FcVal::Num(nums.iter().copied().sum::<f64>() / nums.len() as f64)
            }
        }
        "min" => FcVal::Num(nums.into_iter().reduce(f64::min).unwrap_or(0.0)),
        "max" => FcVal::Num(nums.into_iter().reduce(f64::max).unwrap_or(0.0)),
        "count" => FcVal::Num(nums.len() as f64),
        "abs" => FcVal::Num(nums.first().copied().unwrap_or(0.0).abs()),
        "floor" => FcVal::Num(nums.first().copied().unwrap_or(0.0).floor()),
        "ceil" => FcVal::Num(nums.first().copied().unwrap_or(0.0).ceil()),
        "round" => {
            let v = nums.first().copied().unwrap_or(0.0);
            let dec = nums.get(1).copied().unwrap_or(0.0).clamp(0.0, 8.0) as i32;
            let p = 10f64.powi(dec);
            FcVal::Num((v * p).round() / p)
        }
        "mod" => {
            let a = nums.first().copied().unwrap_or(0.0);
            let b = nums.get(1).copied().unwrap_or(0.0);
            FcVal::Num(if b.abs() < 1e-12 { 0.0 } else { a % b })
        }
        "concat" => {
            let mut parts = Vec::new();
            for a in args {
                a.flatten_strings(&mut parts);
            }
            FcVal::Str(parts.concat())
        }
        "upper" => FcVal::Str(args.first().map(FcVal::as_string).unwrap_or_default().to_uppercase()),
        "lower" => FcVal::Str(args.first().map(FcVal::as_string).unwrap_or_default().to_lowercase()),
        "len" => FcVal::Num(args.first().map(FcVal::as_string).unwrap_or_default().chars().count() as f64),
        "hasvalue" => {
            let non_empty = args.first().is_some_and(|v| !v.as_string().trim().is_empty());
            FcVal::Num(if non_empty { 1.0 } else { 0.0 })
        }
        _ => FcVal::Num(0.0),
    }
}

/// Evaluate `<calculate>` FormCalc expressions across bound subforms (up to 3 passes for chains).
fn evaluate_formcalc_fields(subforms: &mut [XfaSubform]) {
    for _pass in 0..3 {
        let env = FcEnv::from_subforms(subforms);
        let mut changed = false;
        for sf in subforms.iter_mut() {
            eval_subform_calcs(sf, &env, &mut changed);
        }
        if !changed {
            break;
        }
    }
}

fn eval_subform_calcs(sf: &mut XfaSubform, env: &FcEnv, changed: &mut bool) {
    let scope = sf.data_path.clone();
    for ch in &mut sf.children {
        match ch {
            XfaNode::Subform(sub) => eval_subform_calcs(sub, env, changed),
            XfaNode::Field(f) => {
                if let Some(script) = &f.calculate {
                    let mut parser = FcParser {
                        tokens: lex_formcalc(script),
                        pos: 0,
                        steps: 0,
                        depth: 0,
                        env,
                        scope_prefix: &scope,
                    };
                    if let Some(val) = parser.eval_script() {
                        let rendered = val.as_string();
                        if rendered != f.value {
                            f.value = rendered;
                            *changed = true;
                        }
                    }
                }
            }
            _ => {}
        }
    }
}
