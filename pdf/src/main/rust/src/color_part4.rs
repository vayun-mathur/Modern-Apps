// Cal*/Lab dictionary readers with indirect-reference deref. Included from `color.rs`.

pub(crate) fn read_white_point_doc(doc: &Document, dict: &lopdf::Dictionary) -> Option<[f64; 3]> {
    let arr = dict.get(b"WhitePoint").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_array().ok())?;
    if arr.len() >= 3 {
        let wp = [
            deref(doc, &arr[0]).and_then(num)?,
            deref(doc, &arr[1]).and_then(num)?,
            deref(doc, &arr[2]).and_then(num)?,
        ];
        if all_finite(&wp) && wp[0] > 0.0 && wp[1] > 0.0 && wp[2] > 0.0 {
            Some(wp)
        } else {
            None
        }
    } else {
        None
    }
}

pub(crate) fn read_black_point_doc(doc: &Document, dict: &lopdf::Dictionary) -> Option<[f64; 3]> {
    let arr = dict.get(b"BlackPoint").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_array().ok())?;
    if arr.len() >= 3 {
        let bp = [
            deref(doc, &arr[0]).and_then(num)?,
            deref(doc, &arr[1]).and_then(num)?,
            deref(doc, &arr[2]).and_then(num)?,
        ];
        if all_finite(&bp) && bp[0] >= 0.0 && bp[1] >= 0.0 && bp[2] >= 0.0 {
            Some(bp)
        } else {
            None
        }
    } else {
        None
    }
}

pub(crate) fn read_gamma_rgb_doc(doc: &Document, dict: &lopdf::Dictionary) -> Option<[f64; 3]> {
    let arr = dict.get(b"Gamma").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_array().ok())?;
    if arr.len() >= 3 {
        let g = [
            deref(doc, &arr[0]).and_then(num)?,
            deref(doc, &arr[1]).and_then(num)?,
            deref(doc, &arr[2]).and_then(num)?,
        ];
        if all_finite(&g) && g[0] > 0.0 && g[1] > 0.0 && g[2] > 0.0 {
            Some(g)
        } else {
            None
        }
    } else {
        None
    }
}

pub(crate) fn read_matrix_cal_doc(doc: &Document, dict: &lopdf::Dictionary) -> Option<[[f64; 3]; 3]> {
    let arr = dict.get(b"Matrix").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_array().ok())?;
    if arr.len() >= 9 {
        let n = |i: usize| deref(doc, &arr[i]).and_then(num);
        let m = [
            [n(0)?, n(3)?, n(6)?],
            [n(1)?, n(4)?, n(7)?],
            [n(2)?, n(5)?, n(8)?],
        ];
        if m.iter().all(|row| all_finite(row)) {
            Some(m)
        } else {
            None
        }
    } else {
        None
    }
}

pub(crate) fn read_lab_range_doc(doc: &Document, dict: &lopdf::Dictionary) -> Option<[[f64; 2]; 2]> {
    let arr = dict.get(b"Range").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_array().ok())?;
    if arr.len() >= 4 {
        let r = [
            deref(doc, &arr[0]).and_then(num)?,
            deref(doc, &arr[1]).and_then(num)?,
            deref(doc, &arr[2]).and_then(num)?,
            deref(doc, &arr[3]).and_then(num)?,
        ];
        if all_finite(&r) {
            Some([[r[0], r[1]], [r[2], r[3]]])
        } else {
            None
        }
    } else {
        None
    }
}

#[cfg(test)]
pub(crate) fn read_white_point(dict: &lopdf::Dictionary) -> Option<[f64; 3]> {
    read_white_point_doc(&Document::with_version("1.7"), dict)
}

#[cfg(test)]
pub(crate) fn read_gamma_rgb(dict: &lopdf::Dictionary) -> Option<[f64; 3]> {
    read_gamma_rgb_doc(&Document::with_version("1.7"), dict)
}

#[cfg(test)]
pub(crate) fn read_matrix_cal(dict: &lopdf::Dictionary) -> Option<[[f64; 3]; 3]> {
    read_matrix_cal_doc(&Document::with_version("1.7"), dict)
}

#[cfg(test)]
pub(crate) fn read_lab_range(dict: &lopdf::Dictionary) -> Option<[[f64; 2]; 2]> {
    read_lab_range_doc(&Document::with_version("1.7"), dict)
}
