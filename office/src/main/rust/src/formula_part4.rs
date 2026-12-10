// ---- Kotlin-style substring helpers ----------------------------------------

fn substring_before(s: &str, delim: &str) -> String {
    match s.find(delim) {
        Some(i) => s[..i].to_string(),
        None => s.to_string(),
    }
}

fn substring_before_last(s: &str, delim: char, missing: &str) -> String {
    match s.rfind(delim) {
        Some(i) => s[..i].to_string(),
        None => missing.to_string(),
    }
}

fn substring_after_last(s: &str, delim: char) -> String {
    match s.rfind(delim) {
        Some(i) => s[i + delim.len_utf8()..].to_string(),
        None => s.to_string(),
    }
}

// ---- extra coercion helpers ------------------------------------------------

fn ksign(x: f64) -> f64 {
    if x.is_nan() {
        x
    } else if x > 0.0 {
        1.0
    } else if x < 0.0 {
        -1.0
    } else {
        0.0
    }
}

fn avg_of(list: &[f64]) -> f64 {
    if list.is_empty() {
        f64::NAN
    } else {
        list.iter().sum::<f64>() / list.len() as f64
    }
}

fn fact_d(k: i64) -> f64 {
    if k > 170 {
        return f64::INFINITY;
    }
    let mut r = 1.0;
    let mut i = 2;
    while i <= k {
        r *= i as f64;
        i += 1;
    }
    r
}

fn need_args(a: &[ArgThunk], min: usize) -> R<()> {
    if a.len() < min {
        Err(ferr("#VALUE!"))
    } else {
        Ok(())
    }
}

/// Minimum required argument count per built-in function, preventing OOB panics on incomplete formulas.
fn min_args(name: &str) -> usize {
    match name {
        "ABS" | "SQRT" | "INT" | "TRUNC" | "SIGN" | "EXP" | "LN" | "LOG10" | "LOG" | "ROUND"
        | "ROUNDUP" | "ROUNDDOWN" | "CEILING" | "FLOOR" | "NOT" | "ISERROR" | "ISERR" | "ISNA"
        | "ISNUMBER" | "ISTEXT" | "ISBLANK" | "ISLOGICAL" | "CHOOSE" | "INDEX" | "LEN" | "LEFT"
        | "RIGHT" | "UPPER" | "LOWER" | "TRIM" | "PROPER" | "VALUE" | "YEAR" | "MONTH" | "DAY"
        | "HOUR" | "MINUTE" | "SECOND" | "WEEKDAY" | "EVEN" | "ODD" | "FACT" | "SIN" | "COS"
        | "TAN" | "ASIN" | "ACOS" | "ATAN" | "RADIANS" | "DEGREES" | "SWITCH" | "CHAR" | "CODE"
        | "T" | "CLEAN" | "NUMBERVALUE" | "ROWS" | "COLUMNS" | "DATEVALUE" | "WEEKNUM" | "NPV"
        | "ISEVEN" | "ISODD" | "ISFORMULA" | "ISREF" | "ISNONTEXT" | "N" | "TYPE" | "ERROR.TYPE"
        | "SEC" | "CSC" | "COT" | "SINH" | "COSH" | "TANH" | "ASINH" | "ACOSH" | "ATANH"
        | "ARABIC" | "ROMAN" | "FIXED" | "DOLLAR" | "UNICHAR" | "UNICODE" | "ISOWEEKNUM" | "IRR"
        | "INDIRECT" | "HYPERLINK" | "SORT" | "UNIQUE" | "SEQUENCE" | "SUMIFS" | "AVERAGEIFS" => 1,
        "POWER" | "MOD" | "SUMIF" | "AVERAGEIF" | "COUNTIF" | "IF" | "IFERROR" | "IFNA"
        | "MATCH" | "REPT" | "EXACT" | "FIND" | "SEARCH" | "TEXT" | "MROUND" | "COMBIN"
        | "RANDBETWEEN" | "ATAN2" | "RANK" | "LARGE" | "SMALL" | "PERCENTILE" | "TEXTJOIN"
        | "DAYS" | "EDATE" | "EOMONTH" | "NETWORKDAYS" | "WORKDAY" | "QUOTIENT" | "SUMX2PY2"
        | "SUMX2MY2" | "SUMXMY2" | "BASE" | "DECIMAL" | "BITAND" | "BITOR" | "BITXOR"
        | "BITLSHIFT" | "BITRSHIFT" | "CORREL" | "PEARSON" | "COVAR" | "SLOPE" | "INTERCEPT"
        | "QUARTILE" | "PERCENTRANK" | "TEXTBEFORE" | "TEXTAFTER" | "YEARFRAC" | "DAYS360"
        | "LOOKUP" | "ADDRESS" | "FILTER" | "SORTBY" => 2,
        "VLOOKUP" | "HLOOKUP" | "MID" | "SUBSTITUTE" | "DATE" | "TIME" | "DATEDIF" | "PMT"
        | "FV" | "PV" | "NPER" | "FORECAST" | "RATE" | "SLN" | "OFFSET" | "XLOOKUP" | "LET" => 3,
        "REPLACE" | "IPMT" | "PPMT" | "SYD" => 4,
        "CUMIPMT" | "CUMPRINC" => 6,
        _ => 0,
    }
}

impl<'a> Evaluator<'a> {
    /// Evaluates only populated cells in a range (skipping out-of-bounds blanks in O(1)).
    /// Safe for aggregations that ignore `Value::Blank` (SUM/AVERAGE/MIN/MAX/COUNT/COUNTA/PRODUCT).
    fn range_populated_values(
        &mut self,
        r1: i32,
        c1: i32,
        r2: i32,
        c2: i32,
        sheet_ref: &Option<String>,
    ) -> R<Vec<Value>> {
        let target_idx = self.resolve_sheet_idx(sheet_ref)?;
        let rows_len = self.wb.sheets[target_idx].rows.len() as i32;
        if rows_len == 0 {
            return Ok(Vec::new());
        }
        let r_lo = r1.min(r2).max(0);
        let r_hi = r1.max(r2).min(rows_len - 1);
        let c_lo = c1.min(c2).max(0);
        let c_hi = c1.max(c2);
        let mut out = Vec::new();
        for r in r_lo..=r_hi {
            let row_len = self.wb.sheets[target_idx].rows[r as usize].len() as i32;
            if row_len == 0 || c_lo >= row_len {
                continue;
            }
            for c in c_lo..=c_hi.min(row_len - 1) {
                if self.wb.sheets[target_idx].rows[r as usize][c as usize].is_covered {
                    continue;
                }
                out.extend(expand_value(self.eval_on(sheet_ref, r, c)?));
            }
        }
        Ok(out)
    }

    fn all_populated_vals(&mut self, a: &[ArgThunk]) -> R<Vec<Value>> {
        let mut out = Vec::new();
        for t in a {
            match self.t_arg(t)? {
                Arg::Scalar(v) => out.extend(expand_value(v)),
                Arg::RangeRef { r1, c1, r2, c2, sheet } => {
                    out.extend(self.range_populated_values(r1, c1, r2, c2, &sheet)?);
                }
            }
        }
        Ok(out)
    }

    fn count_blank_args(&mut self, a: &[ArgThunk]) -> R<i64> {
        let mut total = 0i64;
        for t in a {
            match self.t_arg(t)? {
                Arg::Scalar(v) => {
                    total += expand_value(v).iter().filter(|x| **x == Value::Blank).count() as i64;
                }
                Arg::RangeRef { r1, c1, r2, c2, sheet } => {
                    let target_idx = self.resolve_sheet_idx(&sheet)?;
                    let rows_len = self.wb.sheets[target_idx].rows.len() as i32;
                    let (r_lo, r_hi) = (r1.min(r2), r1.max(r2));
                    let (c_lo, c_hi) = (c1.min(c2), c1.max(c2));
                    let cols_span = (c_hi - c_lo + 1).max(0) as i64;
                    let mut in_bounds_rows = 0i64;
                    for r in r_lo.max(0)..=r_hi.min(rows_len - 1) {
                        in_bounds_rows += 1;
                        let row_len = self.wb.sheets[target_idx].rows[r as usize].len() as i32;
                        let mut in_bounds_cols = 0i64;
                        for c in c_lo.max(0)..=c_hi.min(row_len - 1) {
                            in_bounds_cols += 1;
                            if self.wb.sheets[target_idx].rows[r as usize][c as usize].is_covered {
                                continue;
                            }
                            let vs = expand_value(self.eval_on(&sheet, r, c)?);
                            total += vs.iter().filter(|x| **x == Value::Blank).count() as i64;
                        }
                        total += (cols_span - in_bounds_cols).max(0);
                    }
                    let rows_span = (r_hi - r_lo + 1).max(0) as i64;
                    total += (rows_span - in_bounds_rows).max(0) * cols_span;
                }
            }
        }
        Ok(total)
    }

    /// Evaluates a range clipped to the target sheet's populated row/column extent when a
    /// whole-column/row span exceeds the sheet, avoiding 1M-cell allocations in multi-criteria /
    /// array functions. Preserves positional alignment across paired ranges up to `max_rows` / `max_cols`.
    fn range_values_clamped(&mut self, arg: &Arg, max_r: i32, max_c: i32) -> R<Vec<Value>> {
        match arg {
            Arg::Scalar(v) => Ok(expand_value(v.clone())),
            Arg::RangeRef { r1, c1, r2, c2, sheet } => {
                let (r_lo, r_hi) = ((*r1).min(*r2), (*r1).max(*r2));
                let (c_lo, c_hi) = ((*c1).min(*c2), (*c1).max(*c2));
                let eff_r_hi = r_hi.min(r_lo + max_r - 1);
                let eff_c_hi = c_hi.min(c_lo + max_c - 1);
                if eff_r_hi < r_lo || eff_c_hi < c_lo {
                    return Ok(Vec::new());
                }
                self.range_values(r_lo, c_lo, eff_r_hi, eff_c_hi, sheet)
            }
        }
    }

    /// Populated extent (rows, cols) needed to cover all populated cells referenced by `args`.
    fn populated_extent(&self, args: &[Arg]) -> R<(i32, i32)> {
        let mut max_r = 0i32;
        let mut max_c = 0i32;
        for arg in args {
            if let Arg::RangeRef { r1, c1, r2, c2, sheet } = arg {
                let idx = self.resolve_sheet_idx(sheet)?;
                let sh = &self.wb.sheets[idx];
                let (r_lo, r_hi) = ((*r1).min(*r2), (*r1).max(*r2));
                let (c_lo, c_hi) = ((*c1).min(*c2), (*c1).max(*c2));
                let pop_r = (sh.rows.len() as i32 - r_lo).clamp(0, r_hi - r_lo + 1);
                max_r = max_r.max(pop_r);
                let r_end = r_hi.min(sh.rows.len() as i32 - 1);
                for r in r_lo.max(0)..=r_end {
                    let pop_c = (sh.rows[r as usize].len() as i32 - c_lo).clamp(0, c_hi - c_lo + 1);
                    max_c = max_c.max(pop_c);
                }
            }
        }
        Ok((max_r, max_c))
    }

    fn count_if_range(&mut self, arg: &Arg, crit: &Value) -> R<i64> {
        match arg {
            Arg::Scalar(v) => {
                let mut count = 0i64;
                for cv in expand_value(v.clone()) {
                    if self.matches_criteria(&cv, crit)? {
                        count += 1;
                    }
                }
                Ok(count)
            }
            Arg::RangeRef { r1, c1, r2, c2, sheet } => {
                let target_idx = self.resolve_sheet_idx(sheet)?;
                let rows_len = self.wb.sheets[target_idx].rows.len() as i32;
                let (r_lo, r_hi) = ((*r1).min(*r2), (*r1).max(*r2));
                let (c_lo, c_hi) = ((*c1).min(*c2), (*c1).max(*c2));
                let cols_span = (c_hi - c_lo + 1).max(0) as i64;
                let blank_matches = self.matches_criteria(&Value::Blank, crit)?;
                let mut count = 0i64;
                let mut in_bounds_rows = 0i64;
                for r in r_lo.max(0)..=r_hi.min(rows_len - 1) {
                    in_bounds_rows += 1;
                    let row_len = self.wb.sheets[target_idx].rows[r as usize].len() as i32;
                    let mut in_bounds_cols = 0i64;
                    for c in c_lo.max(0)..=c_hi.min(row_len - 1) {
                        in_bounds_cols += 1;
                        if self.wb.sheets[target_idx].rows[r as usize][c as usize].is_covered {
                            continue;
                        }
                        for cv in expand_value(self.eval_on(sheet, r, c)?) {
                            if self.matches_criteria(&cv, crit)? {
                                count += 1;
                            }
                        }
                    }
                    if blank_matches {
                        count += (cols_span - in_bounds_cols).max(0);
                    }
                }
                if blank_matches {
                    let rows_span = (r_hi - r_lo + 1).max(0) as i64;
                    count += (rows_span - in_bounds_rows).max(0) * cols_span;
                }
                Ok(count)
            }
        }
    }
}

fn gcd_l(x: i64, y: i64) -> i64 {
    let mut a = x.unsigned_abs();
    let mut b = y.unsigned_abs();
    while b != 0 {
        let t = a % b;
        a = b;
        b = t;
    }
    a.min(i64::MAX as u64) as i64
}

fn roman_to_arabic(roman: &str) -> i32 {
    let map = |c: char| match c {
        'I' => 1,
        'V' => 5,
        'X' => 10,
        'L' => 50,
        'C' => 100,
        'D' => 500,
        'M' => 1000,
        _ => 0,
    };
    let s: Vec<char> = roman.trim().to_uppercase().chars().collect();
    let mut total = 0;
    for i in 0..s.len() {
        let cur = map(s[i]);
        if cur == 0 {
            continue;
        }
        let next = if i + 1 < s.len() { map(s[i + 1]) } else { 0 };
        if cur < next {
            total -= cur;
        } else {
            total += cur;
        }
    }
    total
}

fn arabic_to_roman(value: i32) -> String {
    if value <= 0 || value >= 4000 {
        return value.to_string();
    }
    let nums = [1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1];
    let syms = [
        "M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I",
    ];
    let mut v = value;
    let mut sb = String::new();
    for i in 0..nums.len() {
        while v >= nums[i] {
            sb.push_str(syms[i]);
            v -= nums[i];
        }
    }
    sb
}
