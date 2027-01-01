//! Pure-Rust WGS-84 SGP4 + Deep-Space SDP4 + Station-Kept J2/J4 Hybrid orbital
//! propagator. Zero external crates; runs on Android via JNI and host `cargo test`.

use std::f64::consts::PI;

use crate::satellites_deep::DeepSpaceState;
use crate::satellites_topo::{
    eci_to_topocentric, normalize_2pi, TopocentricState, J2, J3OJ2, J4, MIN_PER_DAY, R_E, TWO_PI,
    VKM_PER_SEC, XKE,
};

pub const ELEMENT_STRIDE: usize = 10;

const STATION_KEPT_FULL_DRAG_MIN: f64 = 14.0 * MIN_PER_DAY;
const STATION_KEPT_RAMP_MIN: f64 = 7.0 * MIN_PER_DAY;
const MIN_SAFE_PERIGEE_KM: f64 = 150.0;

/// Numeric orbital elements unpacked from one TLE record.
#[derive(Clone, Copy, Debug)]
pub struct SatElements {
    pub epoch_jd: f64,
    pub inclo: f64,
    pub nodeo: f64,
    pub ecco: f64,
    pub argpo: f64,
    pub mo: f64,
    pub no_kozai: f64,
    pub bstar: f64,
    pub std_mag: f64,
    pub station_kept: bool,
}

impl SatElements {
    pub fn from_slice(s: &[f64]) -> Option<Self> {
        if s.len() < ELEMENT_STRIDE || !s[..ELEMENT_STRIDE].iter().all(|v| v.is_finite()) {
            return None;
        }
        let no_kozai = s[6];
        let ecco = s[3];
        if no_kozai <= 0.0 || !(0.0..0.999).contains(&ecco) {
            return None;
        }
        Some(Self {
            epoch_jd: s[0],
            inclo: s[1],
            nodeo: s[2],
            ecco,
            argpo: s[4],
            mo: s[5],
            no_kozai,
            bstar: s[7],
            std_mag: s[8],
            station_kept: s[9] >= 0.5,
        })
    }
}

/// Initialized WGS-84 SGP4 / SDP4 + station-kept J2/J4 hybrid model.
#[derive(Clone, Debug)]
pub struct Sgp4Model {
    el: SatElements,
    no_unkozai: f64,
    aodp: f64,
    isimp: bool,
    cc1: f64,
    cc4: f64,
    cc5: f64,
    d2: f64,
    d3: f64,
    d4: f64,
    delmo: f64,
    eta: f64,
    argpdot: f64,
    omgcof: f64,
    sinmao: f64,
    t2cof: f64,
    t3cof: f64,
    t4cof: f64,
    t5cof: f64,
    x1mth2: f64,
    x7thm1: f64,
    mdot: f64,
    nodedot: f64,
    xlcof: f64,
    xmcof: f64,
    xnodcf: f64,
    aycof: f64,
    con41: f64,
    deep: Option<DeepSpaceState>,
}

impl Sgp4Model {
    pub fn new(el: SatElements) -> Self {
        let cosio = el.inclo.cos();
        let sinio = el.inclo.sin();
        let cosio2 = cosio * cosio;
        let cosio4 = cosio2 * cosio2;
        let x3thm1 = 3.0 * cosio2 - 1.0;
        let eosq = el.ecco * el.ecco;
        let betao2 = (1.0 - eosq).max(1e-9);
        let betao = betao2.sqrt();

        // Un-Kozai Brouwer mean motion (Vallado sgp4init)
        let a1 = (XKE / el.no_kozai).powf(2.0 / 3.0);
        let del1 = 1.5 * (0.5 * J2) * x3thm1 / (a1 * a1 * betao * betao2);
        let ao = a1 * (1.0 - del1 * (1.0 / 3.0 + del1 * (1.0 + 134.0 / 81.0 * del1)));
        let delo = 1.5 * (0.5 * J2) * x3thm1 / (ao * ao * betao * betao2);
        let no_unkozai = el.no_kozai / (1.0 + delo);
        let aodp = (XKE / no_unkozai).powf(2.0 / 3.0);

        let perige = (aodp * (1.0 - el.ecco) - 1.0) * R_E;
        let isimp = perige < 220.0;

        let (sfour, qzms24) = if perige < 156.0 {
            let s_km = if perige < 98.0 { 20.0 } else { perige - 78.0 };
            (s_km / R_E + 1.0, ((120.0 - s_km) / R_E).powi(4))
        } else {
            (78.0 / R_E + 1.0, ((120.0 - 78.0) / R_E).powi(4))
        };

        let pinvsq = 1.0 / (aodp * aodp * betao2 * betao2);
        let tsi = 1.0 / (aodp - sfour).max(1e-6);
        let eta = aodp * el.ecco * tsi;
        let etasq = eta * eta;
        let eeta = el.ecco * eta;
        let psisq = (1.0 - etasq).abs().max(1e-9);
        let coef = qzms24 * tsi.powi(4);
        let coef1 = coef / psisq.powf(3.5);
        let cc2 = coef1
            * no_unkozai
            * (aodp * (1.0 + 1.5 * etasq + eeta * (4.0 + etasq))
                + 0.375 * J2 * tsi / psisq * x3thm1 * (8.0 + 3.0 * etasq * (8.0 + etasq)));
        let cc1 = el.bstar * cc2;
        let cc3 = if el.ecco > 1.0e-4 {
            -2.0 * coef * tsi * J3OJ2 * no_unkozai * sinio / el.ecco
        } else {
            0.0
        };
        let x1mth2 = 1.0 - cosio2;
        let cc4 = 2.0
            * no_unkozai
            * coef1
            * aodp
            * betao2
            * (eta * (2.0 + 0.5 * etasq) + el.ecco * (0.5 + 2.0 * etasq)
                - J2 * tsi / (aodp * psisq)
                    * (-3.0 * x3thm1 * (1.0 - 2.0 * eeta + etasq * (1.5 - 0.5 * eeta))
                        + 0.75
                            * x1mth2
                            * (2.0 * etasq - eeta * (1.0 + etasq))
                            * (2.0 * el.argpo).cos()));
        let cc5 = 2.0 * coef1 * aodp * betao2 * (1.0 + 2.75 * (etasq + eeta) + eeta * etasq);

        // J2 + J2^2 + J4 secular rates (Brouwer-Lyddane / Vallado)
        let con42 = 1.0 - 5.0 * cosio2;
        let con41 = -con42 - cosio2 - cosio2;
        let x7thm1 = 7.0 * cosio2 - 1.0;
        let temp1 = 1.5 * J2 * pinvsq * no_unkozai;
        let temp2 = 0.5 * temp1 * J2 * pinvsq;
        let temp3 = -0.46875 * J4 * pinvsq * pinvsq * no_unkozai;
        let mdot = no_unkozai
            + 0.5 * temp1 * betao * x3thm1
            + 0.0625 * temp2 * betao * (13.0 - 78.0 * cosio2 + 137.0 * cosio4);
        let argpdot = -0.5 * temp1 * con42
            + 0.0625 * temp2 * (7.0 - 114.0 * cosio2 + 395.0 * cosio4)
            + temp3 * (3.0 - 36.0 * cosio2 + 49.0 * cosio4);
        let xhdot1 = -temp1 * cosio;
        let nodedot = xhdot1
            + (0.5 * temp2 * (4.0 - 19.0 * cosio2) + 2.0 * temp3 * (3.0 - 7.0 * cosio2)) * cosio;

        let omgcof = el.bstar * cc3 * el.argpo.cos();
        let xmcof =
            if el.ecco > 1.0e-4 { -(2.0 / 3.0) * coef * el.bstar / eeta.max(1e-12) } else { 0.0 };
        let xnodcf = 3.5 * betao2 * xhdot1 * cc1;
        let t2cof = 1.5 * cc1;
        let denom_l = if (cosio + 1.0).abs() > 1.5e-12 { 1.0 + cosio } else { 1.5e-12 };
        let xlcof = -0.25 * J3OJ2 * sinio * (3.0 + 5.0 * cosio) / denom_l;
        let aycof = -0.5 * J3OJ2 * sinio;
        let delmo = (1.0 + eta * el.mo.cos()).powi(3);
        let sinmao = el.mo.sin();

        let deep = if TWO_PI / no_unkozai >= 225.0 {
            Some(DeepSpaceState::init(
                el.epoch_jd,
                el.ecco,
                el.argpo,
                el.inclo,
                el.nodeo,
                el.mo,
                no_unkozai,
                mdot,
                argpdot,
                nodedot,
            ))
        } else {
            None
        };

        let (d2, d3, d4, t3cof, t4cof, t5cof) = if !isimp && deep.is_none() {
            let c1sq = cc1 * cc1;
            let d2 = 4.0 * aodp * tsi * c1sq;
            let temp = d2 * tsi * cc1 / 3.0;
            let d3 = (17.0 * aodp + sfour) * temp;
            let d4 = 0.5 * temp * aodp * tsi * (221.0 * aodp + 31.0 * sfour) * cc1;
            let t3cof = d2 + 2.0 * c1sq;
            let t4cof = 0.25 * (3.0 * d3 + cc1 * (12.0 * d2 + 10.0 * c1sq));
            let t5cof = 0.2
                * (3.0 * d4 + 12.0 * cc1 * d3 + 6.0 * d2 * d2 + 15.0 * c1sq * (2.0 * d2 + c1sq));
            (d2, d3, d4, t3cof, t4cof, t5cof)
        } else {
            (0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        };

        Self {
            el,
            no_unkozai,
            aodp,
            isimp,
            cc1,
            cc4,
            cc5,
            d2,
            d3,
            d4,
            delmo,
            eta,
            argpdot,
            omgcof,
            sinmao,
            t2cof,
            t3cof,
            t4cof,
            t5cof,
            x1mth2,
            x7thm1,
            mdot,
            nodedot,
            xlcof,
            xmcof,
            xnodcf,
            aycof,
            con41,
            deep,
        }
    }

    pub fn period_min(&self) -> f64 {
        TWO_PI / self.no_unkozai
    }

    pub fn is_geostationary(&self) -> bool {
        let p = self.period_min();
        (p - 1436.07).abs() < 40.0 && self.el.ecco < 0.05 && self.el.inclo < 15.0_f64.to_radians()
    }

    /// Propagate to `tsince` minutes from epoch, returning TEME ECI `(r_km, v_km_s)`.
    pub fn propagate_eci(&self, tsince: f64) -> Option<([f64; 3], [f64; 3])> {
        let xmdf = self.el.mo + self.mdot * tsince;
        let argpdf = self.el.argpo + self.argpdot * tsince;
        let nodedf = self.el.nodeo + self.nodedot * tsince;

        let mut argpm = argpdf;
        let mut mm = xmdf;
        let mut xnodem = nodedf;
        let mut inclm = self.el.inclo;
        let mut nm = self.no_unkozai;
        let mut em = self.el.ecco;
        let am;

        if let Some(ref ds) = self.deep {
            ds.apply(
                tsince,
                self.no_unkozai,
                self.el.argpo,
                &mut em,
                &mut argpm,
                &mut inclm,
                &mut xnodem,
                &mut mm,
                &mut nm,
            );
            em = em.clamp(1.0e-6, 0.999);
            if nm <= 1.0e-9 {
                nm = self.no_unkozai;
            }
            am = (XKE / nm).powf(2.0 / 3.0);
        } else {
            // Near-Earth SGP4 with C1-smooth station-kept J2+J4 long-horizon stabilization:
            // - |dt| <= 14d: full WGS-84 SGP4 with atmospheric drag B*
            // - 14d..21d (station_kept): smooth cosine ramp back to operational mean altitude
            // - |dt| >= 21d (or if drag would drop perigee < 150 km): pure J2+J2^2+J4 secular
            let drag_weight = if self.el.station_kept {
                let abs_t = tsince.abs();
                if abs_t <= STATION_KEPT_FULL_DRAG_MIN {
                    1.0
                } else if abs_t >= STATION_KEPT_FULL_DRAG_MIN + STATION_KEPT_RAMP_MIN {
                    0.0
                } else {
                    let u = (abs_t - STATION_KEPT_FULL_DRAG_MIN) / STATION_KEPT_RAMP_MIN;
                    0.5 * (1.0 + (PI * u).cos())
                }
            } else {
                1.0
            };

            if drag_weight > 0.0 {
                let t_eval = if self.el.station_kept {
                    tsince.clamp(-STATION_KEPT_FULL_DRAG_MIN, STATION_KEPT_FULL_DRAG_MIN)
                } else {
                    tsince
                };
                let (d_am, d_em, d_argpm, d_mm, d_nodem) =
                    self.apply_near_earth_drag(t_eval, xmdf, argpdf, nodedf);
                let blended_am = self.aodp + drag_weight * (d_am - self.aodp);
                let blended_em = self.el.ecco + drag_weight * (d_em - self.el.ecco);
                let perigee_km = (blended_am * (1.0 - blended_em) - 1.0) * R_E;
                if blended_am.is_finite()
                    && blended_em.is_finite()
                    && (0.0..0.999).contains(&blended_em)
                    && perigee_km >= MIN_SAFE_PERIGEE_KM
                {
                    am = blended_am;
                    em = blended_em;
                    argpm = argpdf + drag_weight * (d_argpm - argpdf);
                    mm = xmdf + drag_weight * (d_mm - xmdf);
                    xnodem = nodedf + drag_weight * (d_nodem - nodedf);
                } else {
                    am = self.aodp;
                    em = self.el.ecco;
                }
            } else {
                am = self.aodp;
                em = self.el.ecco;
            }
        }

        em = em.clamp(1.0e-6, 0.999);
        if am <= 1.0 {
            return None;
        }
        let nm_eff = XKE / am.powf(1.5);
        let (sinim, cosim) = (inclm.sin(), inclm.cos());

        // Long-period J3/J2 periodics + Kepler solver
        let axnl = em * argpm.cos();
        let temp = 1.0 / (am * (1.0 - em * em)).max(1e-9);
        let aynl = em * argpm.sin() + temp * self.aycof;
        let xl = normalize_2pi(mm + argpm + xnodem + temp * self.xlcof * axnl);

        let u = normalize_2pi(xl - xnodem);
        let mut eo1 = u;
        let (mut sineo1, mut coseo1) = (0.0, 1.0);
        for _ in 0..10 {
            sineo1 = eo1.sin();
            coseo1 = eo1.cos();
            let denom = (1.0 - coseo1 * axnl - sineo1 * aynl).max(1e-9);
            let tem5 = ((u - aynl * coseo1 + axnl * sineo1 - eo1) / denom).clamp(-0.95, 0.95);
            eo1 += tem5;
            if tem5.abs() < 1.0e-12 {
                break;
            }
        }

        // Short-period J2/J3 osculating updates
        let ecose = axnl * coseo1 + aynl * sineo1;
        let esine = axnl * sineo1 - aynl * coseo1;
        let el2 = axnl * axnl + aynl * aynl;
        let pl = am * (1.0 - el2);
        if pl <= 0.0 {
            return None;
        }
        let rl = am * (1.0 - ecose);
        let rdotl = am.sqrt() * esine / rl;
        let rvdotl = pl.sqrt() / rl;
        let betal = (1.0 - el2).max(1e-9).sqrt();
        let temp = esine / (1.0 + betal);
        let sinu = am / rl * (sineo1 - aynl - axnl * temp);
        let cosu = am / rl * (coseo1 - axnl + aynl * temp);
        let su = sinu.atan2(cosu);
        let sin2u = (cosu + cosu) * sinu;
        let cos2u = 1.0 - 2.0 * sinu * sinu;
        let temp = 1.0 / pl;
        let temp1 = 0.5 * J2 * temp;
        let temp2 = temp1 * temp;

        let (con41_cur, x1mth2_cur, x7thm1_cur) = if self.deep.is_some() {
            (3.0 * cosim * cosim - 1.0, 1.0 - cosim * cosim, 7.0 * cosim * cosim - 1.0)
        } else {
            (self.con41, self.x1mth2, self.x7thm1)
        };

        let rk = rl * (1.0 - 1.5 * temp2 * betal * con41_cur) + 0.5 * temp1 * x1mth2_cur * cos2u;
        if rk < 1.0 {
            return None;
        }
        let uk = su - 0.25 * temp2 * x7thm1_cur * sin2u;
        let xnodek = xnodem + 1.5 * temp2 * cosim * sin2u;
        let xinck = inclm + 1.5 * temp2 * cosim * sinim * cos2u;
        let rdotk = rdotl - nm_eff * temp1 * x1mth2_cur * sin2u / XKE;
        let rfdotk = rvdotl + nm_eff * temp1 * (x1mth2_cur * cos2u + 1.5 * con41_cur) / XKE;

        let (sinsu, cossu) = (uk.sin(), uk.cos());
        let (snod, cnod) = (xnodek.sin(), xnodek.cos());
        let (sini, cosi) = (xinck.sin(), xinck.cos());
        let (xmx, xmy) = (-snod * cosi, cnod * cosi);
        let (ux, uy, uz) = (xmx * sinsu + cnod * cossu, xmy * sinsu + snod * cossu, sini * sinsu);
        let (vx, vy, vz) = (xmx * cossu - cnod * sinsu, xmy * cossu - snod * sinsu, sini * cossu);

        let r_km = [rk * ux * R_E, rk * uy * R_E, rk * uz * R_E];
        let v_km_s = [
            (rdotk * ux + rfdotk * vx) * VKM_PER_SEC,
            (rdotk * uy + rfdotk * vy) * VKM_PER_SEC,
            (rdotk * uz + rfdotk * vz) * VKM_PER_SEC,
        ];
        if r_km.iter().all(|v| v.is_finite()) && v_km_s.iter().all(|v| v.is_finite()) {
            Some((r_km, v_km_s))
        } else {
            None
        }
    }

    fn apply_near_earth_drag(
        &self,
        t: f64,
        xmdf: f64,
        argpdf: f64,
        nodedf: f64,
    ) -> (f64, f64, f64, f64, f64) {
        let t2 = t * t;
        let xnodem = nodedf + self.xnodcf * t2;
        let mut tempa = 1.0 - self.cc1 * t;
        let mut tempe = self.el.bstar * self.cc4 * t;
        let mut templ = self.t2cof * t2;
        let mut argpm = argpdf;
        let mut mm = xmdf;

        if !self.isimp {
            let delomg = self.omgcof * t;
            let delm = if self.el.ecco > 1.0e-4 {
                self.xmcof * ((1.0 + self.eta * xmdf.cos()).powi(3) - self.delmo)
            } else {
                0.0
            };
            let temp = delomg + delm;
            mm = xmdf + temp;
            argpm = argpdf - temp;
            let t3 = t2 * t;
            let t4 = t3 * t;
            tempa -= self.d2 * t2 + self.d3 * t3 + self.d4 * t4;
            tempe += self.el.bstar * self.cc5 * (mm.sin() - self.sinmao);
            templ += self.t3cof * t3 + t4 * (self.t4cof + t * self.t5cof);
        }

        let am = self.aodp * tempa * tempa;
        let em = self.el.ecco - tempe;
        mm += self.no_unkozai * templ;
        (am, em, argpm, mm, xnodem)
    }

    /// Topocentric state at Julian Date `jd`.
    pub fn topocentric_at(
        &self,
        jd: f64,
        lat_rad: f64,
        lon_rad: f64,
        alt_km: f64,
    ) -> Option<TopocentricState> {
        let tsince = (jd - self.el.epoch_jd) * MIN_PER_DAY;
        let (r_eci, v_eci) = self.propagate_eci(tsince)?;
        Some(eci_to_topocentric(r_eci, v_eci, jd, lat_rad, lon_rad, alt_km, self.el.std_mag))
    }
}
