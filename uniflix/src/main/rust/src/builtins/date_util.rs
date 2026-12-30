//! Pure-Rust UTC calendar arithmetic, ISO-8601 formatting, and JS `Date` string parsing.

const MS_PER_DAY: i64 = 86_400_000;
const MS_PER_HOUR: i64 = 3_600_000;
const MS_PER_MINUTE: i64 = 60_000;
const MS_PER_SECOND: i64 = 1_000;

/// ECMAScript `TimeClip` bound (`±100_000_000` days from Unix epoch).
const MAX_JS_TIMESTAMP_MS: i64 = 8_640_000_000_000_000;

/// Returns `true` if `y` is a leap year in the proleptic Gregorian calendar.
pub fn is_leap_year(y: i64) -> bool {
    y.rem_euclid(4) == 0 && (y.rem_euclid(100) != 0 || y.rem_euclid(400) == 0)
}

/// Returns the number of days in month `m` (`1..=12`) of year `y`, or `0` if `m` is out of range.
pub fn days_in_month(y: i64, m: u32) -> u32 {
    match m {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if is_leap_year(y) => 29,
        2 => 28,
        _ => 0,
    }
}

/// Converts a proleptic Gregorian date `(y, m, d)` (1-based `m` and `d`) to days since `1970-01-01`
/// using Howard Hinnant's civil calendar algorithm.
pub fn days_from_civil(y: i64, m: u32, d: u32) -> i64 {
    let m = i64::from(m);
    let d = i64::from(d);
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// Converts days since `1970-01-01` to a proleptic Gregorian date `(year, month, day)`
/// using Howard Hinnant's civil calendar algorithm.
pub fn civil_from_days(z: i64) -> (i64, u32, u32) {
    let z = z + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if m <= 2 { y + 1 } else { y };
    (y, m as u32, d as u32)
}

/// Decomposed UTC calendar date and time with millisecond precision.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct UtcDateTime {
    /// Proleptic Gregorian year (`0` = 1 BCE).
    pub year: i64,
    /// Month of year (`1..=12`).
    pub month: u32,
    /// Day of month (`1..=31`).
    pub day: u32,
    /// Hour of day (`0..=23`).
    pub hour: u32,
    /// Minute of hour (`0..=59`).
    pub minute: u32,
    /// Second of minute (`0..=59`).
    pub second: u32,
    /// Millisecond of second (`0..=999`).
    pub millis: u32,
}

impl UtcDateTime {
    /// Decomposes Unix epoch milliseconds into UTC calendar components.
    ///
    /// Returns `None` outside the ECMAScript `Date` range (`±8.64e15` ms).
    pub fn from_timestamp_millis(ms: i64) -> Option<Self> {
        if !(-MAX_JS_TIMESTAMP_MS..=MAX_JS_TIMESTAMP_MS).contains(&ms) {
            return None;
        }
        let days = ms.div_euclid(MS_PER_DAY);
        let tod = ms.rem_euclid(MS_PER_DAY) as u64;
        let (year, month, day) = civil_from_days(days);
        let hour = (tod / 3_600_000) as u32;
        let rem = tod % 3_600_000;
        let minute = (rem / 60_000) as u32;
        let rem = rem % 60_000;
        let second = (rem / 1_000) as u32;
        let millis = (rem % 1_000) as u32;
        Some(Self { year, month, day, hour, minute, second, millis })
    }

    /// Converts validated UTC calendar components into Unix epoch milliseconds.
    ///
    /// Returns `None` if any field is out of range or the resulting timestamp exceeds the
    /// ECMAScript `Date` range.
    pub fn to_timestamp_millis(self) -> Option<i64> {
        if !(-300_000..=300_000).contains(&self.year) {
            return None;
        }
        let max_day = days_in_month(self.year, self.month);
        if max_day == 0
            || self.day == 0
            || self.day > max_day
            || self.hour >= 24
            || self.minute >= 60
            || self.second >= 60
            || self.millis >= 1_000
        {
            return None;
        }
        let days = days_from_civil(self.year, self.month, self.day);
        let day_ms = days.checked_mul(MS_PER_DAY)?;
        let tod_ms = i64::from(self.hour) * MS_PER_HOUR
            + i64::from(self.minute) * MS_PER_MINUTE
            + i64::from(self.second) * MS_PER_SECOND
            + i64::from(self.millis);
        let total = day_ms.checked_add(tod_ms)?;
        (-MAX_JS_TIMESTAMP_MS..=MAX_JS_TIMESTAMP_MS).contains(&total).then_some(total)
    }
}

/// Formats epoch milliseconds as an ISO-8601 UTC timestamp string (`YYYY-MM-DDTHH:MM:SS.mmmZ`),
/// or `"Invalid Date"` when `ms` is non-finite or out of range.
pub fn format_iso_millis(ms: f64) -> String {
    if !ms.is_finite() || ms.abs() > MAX_JS_TIMESTAMP_MS as f64 {
        return "Invalid Date".to_string();
    }
    let Some(dt) = UtcDateTime::from_timestamp_millis(ms.trunc() as i64) else {
        return "Invalid Date".to_string();
    };
    let year_str = if dt.year < 0 {
        format!("-{:06}", dt.year.unsigned_abs())
    } else if dt.year > 9_999 {
        format!("+{:06}", dt.year)
    } else {
        format!("{:04}", dt.year)
    };
    format!(
        "{year_str}-{:02}-{:02}T{:02}:{:02}:{:02}.{:03}Z",
        dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.millis
    )
}

/// Parses a date string in RFC 3339 / ISO-8601, RFC 2822, `YYYY-MM-DD`, or `YYYY-MM-DD HH:MM:SS`
/// format into Unix epoch milliseconds, returning `f64::NAN` on invalid input.
pub fn parse_date_string(s: &str) -> f64 {
    let trimmed = s.trim();
    if let Some(ms) = parse_iso_or_ymd(trimmed).or_else(|| parse_rfc2822(trimmed)) {
        return ms as f64;
    }
    f64::NAN
}

fn parse_digits_u32(bytes: &[u8]) -> Option<u32> {
    if bytes.is_empty() {
        return None;
    }
    let mut acc = 0u32;
    for &b in bytes {
        if !b.is_ascii_digit() {
            return None;
        }
        acc = acc.checked_mul(10)?.checked_add(u32::from(b - b'0'))?;
    }
    Some(acc)
}

fn apply_tz_offset(dt: UtcDateTime, offset_ms: i64) -> Option<i64> {
    let utc = dt.to_timestamp_millis()?.checked_sub(offset_ms)?;
    (-MAX_JS_TIMESTAMP_MS..=MAX_JS_TIMESTAMP_MS).contains(&utc).then_some(utc)
}

fn parse_signed_hhmm_ms(bytes: &[u8], allow_colon: bool) -> Option<i64> {
    let sign = match bytes.first() {
        Some(b'+') => 1i64,
        Some(b'-') => -1i64,
        _ => return None,
    };
    let rest = bytes.get(1..)?;
    let (hh, mm) = if allow_colon && rest.len() == 5 && rest.get(2) == Some(&b':') {
        (parse_digits_u32(rest.get(0..2)?)?, parse_digits_u32(rest.get(3..5)?)?)
    } else if rest.len() == 4 {
        (parse_digits_u32(rest.get(0..2)?)?, parse_digits_u32(rest.get(2..4)?)?)
    } else {
        return None;
    };
    if hh >= 24 || mm >= 60 {
        return None;
    }
    Some(sign * (i64::from(hh) * MS_PER_HOUR + i64::from(mm) * MS_PER_MINUTE))
}

fn parse_iso_year(bytes: &[u8]) -> Option<(i64, &[u8])> {
    match bytes.first() {
        Some(b'+' | b'-') => {
            let neg = bytes.first() == Some(&b'-');
            let mag = i64::from(parse_digits_u32(bytes.get(1..7)?)?);
            Some((if neg { -mag } else { mag }, bytes.get(7..)?))
        }
        _ => Some((i64::from(parse_digits_u32(bytes.get(0..4)?)?), bytes.get(4..)?)),
    }
}

fn parse_frac_millis(bytes: &[u8]) -> Option<(u32, &[u8])> {
    if bytes.first() != Some(&b'.') {
        return Some((0, bytes));
    }
    let after_dot = bytes.get(1..)?;
    let count = after_dot.iter().take_while(|b| b.is_ascii_digit()).count();
    if count == 0 || count > 9 {
        return None;
    }
    let digit = |i: usize| -> u32 {
        if i < count {
            u32::from(after_dot.get(i).copied().unwrap_or(b'0') - b'0')
        } else {
            0
        }
    };
    Some((digit(0) * 100 + digit(1) * 10 + digit(2), after_dot.get(count..)?))
}

fn parse_iso_or_ymd(s: &str) -> Option<i64> {
    let (year, rest) = parse_iso_year(s.as_bytes())?;
    if rest.first() != Some(&b'-') || rest.get(3) != Some(&b'-') {
        return None;
    }
    let month = parse_digits_u32(rest.get(1..3)?)?;
    let day = parse_digits_u32(rest.get(4..6)?)?;
    let after_date = rest.get(6..)?;
    if after_date.is_empty() {
        return UtcDateTime { year, month, day, hour: 0, minute: 0, second: 0, millis: 0 }
            .to_timestamp_millis();
    }
    if !matches!(after_date.first(), Some(b'T' | b't' | b' ')) {
        return None;
    }
    let tb = after_date.get(1..)?;
    if tb.get(2) != Some(&b':') {
        return None;
    }
    let hour = parse_digits_u32(tb.get(0..2)?)?;
    let minute = parse_digits_u32(tb.get(3..5)?)?;
    let (second, millis, tz_bytes) = if tb.get(5) == Some(&b':') {
        let sec = parse_digits_u32(tb.get(6..8)?)?;
        let (ms, tail) = parse_frac_millis(tb.get(8..)?)?;
        (sec, ms, tail)
    } else {
        (0, 0, tb.get(5..)?)
    };
    let offset_ms = if tz_bytes.is_empty() || tz_bytes == b"Z" || tz_bytes == b"z" {
        0
    } else {
        parse_signed_hhmm_ms(tz_bytes, true)?
    };
    apply_tz_offset(UtcDateTime { year, month, day, hour, minute, second, millis }, offset_ms)
}

fn parse_rfc2822_month(s: &str) -> Option<u32> {
    const MONTHS: [&str; 12] =
        ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"];
    MONTHS.iter().position(|&m| s.eq_ignore_ascii_case(m)).map(|i| i as u32 + 1)
}

fn parse_hms(bytes: &[u8]) -> Option<(u32, u32, u32)> {
    if bytes.len() == 5 && bytes.get(2) == Some(&b':') {
        Some((parse_digits_u32(bytes.get(0..2)?)?, parse_digits_u32(bytes.get(3..5)?)?, 0))
    } else if bytes.len() == 8 && bytes.get(2) == Some(&b':') && bytes.get(5) == Some(&b':') {
        Some((
            parse_digits_u32(bytes.get(0..2)?)?,
            parse_digits_u32(bytes.get(3..5)?)?,
            parse_digits_u32(bytes.get(6..8)?)?,
        ))
    } else {
        None
    }
}

fn parse_rfc2822_tz_offset_ms(tz: &str) -> Option<i64> {
    const ZONES: [(&str, i64); 12] = [
        ("gmt", 0),
        ("utc", 0),
        ("ut", 0),
        ("z", 0),
        ("edt", -4),
        ("est", -5),
        ("cdt", -5),
        ("cst", -6),
        ("mdt", -6),
        ("mst", -7),
        ("pdt", -7),
        ("pst", -8),
    ];
    if let Some(ms) = parse_signed_hhmm_ms(tz.as_bytes(), false) {
        return Some(ms);
    }
    ZONES.iter().find(|&&(n, _)| tz.eq_ignore_ascii_case(n)).map(|&(_, h)| h * MS_PER_HOUR)
}

fn parse_rfc2822(s: &str) -> Option<i64> {
    const DAYS: [&str; 7] = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"];
    let rest = if let Some((weekday, after_comma)) = s.split_once(',') {
        if !DAYS.iter().any(|&d| weekday.trim().eq_ignore_ascii_case(d)) {
            return None;
        }
        after_comma.trim_start()
    } else {
        s
    };
    let mut parts = rest.split_ascii_whitespace();
    let (day_s, mon_s, yr_s, time_s, tz_s) =
        (parts.next()?, parts.next()?, parts.next()?, parts.next()?, parts.next()?);
    if parts.next().is_some() || !(1..=2).contains(&day_s.len()) {
        return None;
    }
    let day = parse_digits_u32(day_s.as_bytes())?;
    let month = parse_rfc2822_month(mon_s)?;
    let year = match yr_s.len() {
        2 => {
            let y = i64::from(parse_digits_u32(yr_s.as_bytes())?);
            if y < 50 {
                2000 + y
            } else {
                1900 + y
            }
        }
        4 => i64::from(parse_digits_u32(yr_s.as_bytes())?),
        _ => return None,
    };
    let (hour, minute, second) = parse_hms(time_s.as_bytes())?;
    let offset_ms = parse_rfc2822_tz_offset_ms(tz_s)?;
    apply_tz_offset(UtcDateTime { year, month, day, hour, minute, second, millis: 0 }, offset_ms)
}

#[cfg(test)]
mod tests {
    use super::{
        civil_from_days, days_from_civil, days_in_month, format_iso_millis, is_leap_year,
        parse_date_string, UtcDateTime,
    };

    #[test]
    fn leap_years_and_month_lengths() {
        assert!(!is_leap_year(1900));
        assert!(is_leap_year(2000));
        assert!(is_leap_year(2024));
        assert!(!is_leap_year(2023));
        assert!(is_leap_year(0));
        assert!(!is_leap_year(-1));
        assert_eq!(days_in_month(1900, 2), 28);
        assert_eq!(days_in_month(2000, 2), 29);
        assert_eq!(days_in_month(2024, 2), 29);
        assert_eq!(days_in_month(2024, 4), 30);
        assert_eq!(days_in_month(2024, 12), 31);
        assert_eq!(days_in_month(2024, 0), 0);
        assert_eq!(days_in_month(2024, 13), 0);
    }

    #[test]
    fn civil_round_trip_and_pre_1970() {
        assert_eq!(days_from_civil(1970, 1, 1), 0);
        assert_eq!(days_from_civil(1969, 12, 31), -1);
        assert_eq!(civil_from_days(0), (1970, 1, 1));
        assert_eq!(civil_from_days(-1), (1969, 12, 31));

        let expected = UtcDateTime {
            year: 1966,
            month: 10,
            day: 31,
            hour: 14,
            minute: 13,
            second: 20,
            millis: 0,
        };
        assert_eq!(UtcDateTime::from_timestamp_millis(-100_000_000_000), Some(expected));
        assert_eq!(expected.to_timestamp_millis(), Some(-100_000_000_000));

        assert_eq!(format_iso_millis(-750.0), "1969-12-31T23:59:59.250Z");
        assert_eq!(parse_date_string("1969-12-31T23:59:59.250Z"), -750.0);
        assert_eq!(format_iso_millis(0.0), "1970-01-01T00:00:00.000Z");
        assert_eq!(format_iso_millis(f64::NAN), "Invalid Date");
        assert_eq!(format_iso_millis(f64::INFINITY), "Invalid Date");
        assert_eq!(format_iso_millis(9e15), "Invalid Date");
    }

    #[test]
    fn parse_rfc3339_offsets_and_fraction() {
        let base = UtcDateTime {
            year: 2024,
            month: 2,
            day: 29,
            hour: 12,
            minute: 34,
            second: 56,
            millis: 500,
        }
        .to_timestamp_millis()
        .map(|v| v as f64);
        assert_eq!(base, Some(parse_date_string("2024-02-29T12:34:56.5Z")));
        assert_eq!(base, Some(parse_date_string("2024-02-29t14:34:56.500+02:00")));
        assert_eq!(base, Some(parse_date_string("2024-02-29T07:04:56.500999-05:30")));
    }

    #[test]
    fn parse_rfc2822_and_ymd_formats() {
        assert_eq!(parse_date_string("Thu, 01 Jan 1970 00:00:00 GMT"), 0.0);
        assert_eq!(parse_date_string("1 jan 1970 00:00 +0000"), 0.0);
        assert_eq!(parse_date_string("Wed, 31 Dec 1969 19:00:00 EST"), 0.0);
        assert_eq!(parse_date_string("Thu, 01 Jan 70 00:00:00 UTC"), 0.0);
        assert_eq!(parse_date_string("2024-01-01"), parse_date_string("2024-01-01T00:00:00Z"));
        assert_eq!(
            parse_date_string("2024-01-01 03:04:05"),
            parse_date_string("2024-01-01T03:04:05Z")
        );
        assert_eq!(
            parse_date_string("15 Jun 24 14:30:00 PDT"),
            parse_date_string("2024-06-15T21:30:00Z")
        );
    }

    #[test]
    fn reject_invalid_dates() {
        for bad in [
            "",
            "not a date",
            "1900-02-29",
            "2024-02-30",
            "2024-13-01",
            "2024-00-10",
            "2024-01-01T25:00:00Z",
            "2024-01-01T12:60:00Z",
            "2024-01-01T12:00:60Z",
            "2024-01-01T12:00:00.Z",
            "2024-01-01T12:00:00+25:00",
            "2024-01-01T12:00:00+00:60",
            "Foo, 01 Jan 2024 00:00:00 GMT",
            "30 Feb 2024 00:00:00 GMT",
            "01 Jan 2024 00:00:00 BOGUS",
        ] {
            assert!(parse_date_string(bad).is_nan(), "expected NaN for {bad:?}");
        }
    }
}
