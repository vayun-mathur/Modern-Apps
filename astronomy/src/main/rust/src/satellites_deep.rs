//! Deep-space SDP4 secular, lunar-solar periodic, and synchronous/half-day
//! resonant perturbations for MEO/GEO/HEO satellites (period >= 225 minutes).

use std::f64::consts::PI;

use crate::satellites_topo::{gmst_rad, normalize_2pi, XKE};

const RPTIM: f64 = 0.004_375_269_088_011_3; // Earth rotation rate (rad/min)

/// Deep-space SDP4 state for satellites with orbital period >= 225 minutes.
#[derive(Clone, Debug)]
pub struct DeepSpaceState {
    irez: u8, // 0 = non-resonant, 1 = synchronous (GEO), 2 = half-day (Molniya)
    dedt: f64,
    didt: f64,
    domdt: f64,
    dnodt: f64,
    dmdt: f64,
    s_per: [f64; 12], // se2,se3,si2,si3,sl2,sl3,sl4,sgh2,sgh3,sgh4,sh2,sh3
    l_per: [f64; 12], // ee2,e3,xi2,xi3,xl2,xl3,xl4,xgh2,xgh3,xgh4,xh2,xh3
    zmos: f64,
    zmol: f64,
    gsto: f64,
    res: [f64; 10], // d2201..d5433
    del: [f64; 3],  // del1..del3
    xfact: f64,
    xlamo: f64,
}

impl DeepSpaceState {
    /// Vallado `dscom` + `dsinit` deep-space initialization.
    #[allow(clippy::too_many_arguments)]
    pub fn init(
        epoch_jd: f64,
        ecco: f64,
        argpo: f64,
        inclo: f64,
        nodeo: f64,
        mo: f64,
        no_unkozai: f64,
        mdot: f64,
        argpdot: f64,
        nodedot: f64,
    ) -> Self {
        let ep = epoch_jd - 2433281.5;
        let gsto = gmst_rad(epoch_jd);
        let sinim = inclo.sin();
        let cosim = inclo.cos();
        let sinomm = argpo.sin();
        let cosomm = argpo.cos();
        let emsq = ecco * ecco;
        let rtemsq = (1.0 - emsq).max(1e-9).sqrt();
        let xpidot = argpdot + nodedot;

        let snodm = nodeo.sin();
        let cnodm = nodeo.cos();
        let day = ep + 18261.5;
        let xnodce = normalize_2pi(4.5236020 - 9.2422029e-4 * day);
        let stem = xnodce.sin();
        let ctem = xnodce.cos();
        let zcosil = 0.91375164 - 0.03568096 * ctem;
        let zsinil = (1.0 - zcosil * zcosil).max(0.0).sqrt();
        let zsinhl = 0.089683511 * stem / zsinil.max(1e-12);
        let zcoshl = (1.0 - zsinhl * zsinhl).max(0.0).sqrt();
        let gam = 5.8351514 + 0.0019443680 * day;
        let zx = (0.39785416 * stem / zsinil.max(1e-12))
            .atan2(zcoshl * ctem + 0.91744867 * zsinhl * stem)
            + gam
            - xnodce;
        let (zcosgl, zsingl) = (zx.cos(), zx.sin());

        let (s_sec, s_per) = lunar_solar_terms(
            2.9864797e-6,
            0.01675,
            1.19459e-5,
            0.1945905,
            -0.98088458,
            0.91744867,
            0.39785416,
            cnodm,
            snodm,
            ecco,
            emsq,
            rtemsq,
            inclo,
            sinim,
            cosim,
            sinomm,
            cosomm,
            no_unkozai,
        );
        let (l_sec, l_per) = lunar_solar_terms(
            4.7968065e-7,
            0.05490,
            1.5835218e-4,
            zcosgl,
            zsingl,
            zcosil,
            zsinil,
            cnodm * zcoshl + snodm * zsinhl,
            snodm * zcoshl - cnodm * zsinhl,
            ecco,
            emsq,
            rtemsq,
            inclo,
            sinim,
            cosim,
            sinomm,
            cosomm,
            no_unkozai,
        );

        let dedt = s_sec[0] + l_sec[0];
        let didt = s_sec[1] + l_sec[1];
        let dmdt = s_sec[2] + l_sec[2];
        let domdt = s_sec[3] + l_sec[3];
        let dnodt = s_sec[4] + l_sec[4];
        let zmos = normalize_2pi(6.2565837 + 0.017201977 * ep);
        let zmol = normalize_2pi(4.7199672 + 0.22997150 * day - gam);

        let irez = if (0.0034906585..0.0052359877).contains(&no_unkozai) {
            1
        } else if (8.26e-3..=9.24e-3).contains(&no_unkozai) && ecco >= 0.5 {
            2
        } else {
            0
        };

        let (res, del, xfact, xlamo) = init_resonance(
            irez, ecco, emsq, sinim, cosim, argpo, nodeo, mo, gsto, no_unkozai, mdot, xpidot,
            nodedot, dmdt, domdt, dnodt,
        );

        DeepSpaceState {
            irez,
            dedt,
            didt,
            domdt,
            dnodt,
            dmdt,
            s_per,
            l_per,
            zmos,
            zmol,
            gsto,
            res,
            del,
            xfact,
            xlamo,
        }
    }

    /// Apply deep-space secular, resonant (`dspace`), and periodic (`dpper`) updates.
    #[allow(clippy::too_many_arguments)]
    pub fn apply(
        &self,
        tsince: f64,
        no_unkozai: f64,
        argpo: f64,
        em: &mut f64,
        argpm: &mut f64,
        inclm: &mut f64,
        xnodem: &mut f64,
        mm: &mut f64,
        nm: &mut f64,
    ) {
        *em += self.dedt * tsince;
        *inclm += self.didt * tsince;
        *argpm += self.domdt * tsince;
        *xnodem += self.dnodt * tsince;
        *mm += self.dmdt * tsince;

        if self.irez != 0 {
            let stepp = 720.0;
            let step2 = 259200.0;
            let mut atime = 0.0;
            let mut xli = self.xlamo;
            let mut xni = no_unkozai;
            let delt = if tsince >= 0.0 { stepp } else { -stepp };
            let mut iter = 0;
            while (tsince - atime).abs() >= stepp && iter < 4000 {
                let (xndot, xnddt) = self.resonance_derivs(xli, xni, argpo, atime);
                xli += delt * (xni + self.xfact) + xndot * step2;
                xni += delt * xndot + xnddt * step2;
                atime += delt;
                iter += 1;
            }
            let ft = tsince - atime;
            let (xndot, xnddt) = self.resonance_derivs(xli, xni, argpo, atime);
            *nm = xni + xndot * ft + xnddt * ft * ft * 0.5;
            let xl = xli + (xni + self.xfact) * ft + xndot * ft * ft * 0.5;
            let theta = normalize_2pi(self.gsto + tsince * RPTIM);
            *mm = if self.irez == 1 {
                xl - *xnodem - *argpm + theta
            } else {
                xl - 2.0 * *xnodem + 2.0 * theta
            };
        }

        // Lunar-solar periodic perturbations (`dpper`)
        let (ses, sis, sls, sghs, shs) =
            eval_periodics(self.zmos + 1.19459e-5 * tsince, 0.01675, &self.s_per);
        let (sel, sil, sll, sghl, shl) =
            eval_periodics(self.zmol + 1.5835218e-4 * tsince, 0.05490, &self.l_per);

        *em += ses + sel;
        *inclm += sis + sil;
        let (pe_gh, pe_h, pe_l) = (sghs + sghl, shs + shl, sls + sll);
        if *inclm < 0.0 {
            *inclm = -*inclm;
            *xnodem += PI;
            *argpm -= PI;
        }
        let sinis = inclm.sin();
        if sinis.abs() >= 0.2 {
            let ph = pe_h / sinis;
            *argpm += pe_gh - inclm.cos() * ph;
            *xnodem += ph;
        }
        *mm += pe_l;
    }

    fn resonance_derivs(&self, xli: f64, xni: f64, argpo: f64, atime: f64) -> (f64, f64) {
        let xldot = xni + self.xfact;
        if self.irez == 1 {
            let [d1, d2, d3] = self.del;
            let (a1, a2, a3) =
                (xli - 0.13130908, 2.0 * (xli - 2.8843198), 3.0 * (xli - 0.37448087));
            let xndot = d1 * a1.sin() + d2 * a2.sin() + d3 * a3.sin();
            let xnddt = xldot * (d1 * a1.cos() + 2.0 * d2 * a2.cos() + 3.0 * d3 * a3.cos());
            (xndot, xnddt)
        } else {
            let xomi = argpo + self.domdt * atime;
            let x2omi = xomi + xomi;
            let x2li = xli + xli;
            let r = &self.res;
            let args = [
                (r[0], x2omi + xli - 5.7686396, 1.0),
                (r[1], xli - 5.7686396, 1.0),
                (r[2], xomi + xli - 0.95240898, 1.0),
                (r[3], -xomi + xli - 0.95240898, 1.0),
                (r[4], x2omi + x2li - 1.8014998, 2.0),
                (r[5], x2li - 1.8014998, 2.0),
                (r[6], xomi + xli - 1.0508330, 1.0),
                (r[7], -xomi + xli - 1.0508330, 1.0),
                (r[8], xomi + x2li - 4.4108898, 2.0),
                (r[9], -xomi + x2li - 4.4108898, 2.0),
            ];
            let mut xndot = 0.0;
            let mut xnddt = 0.0;
            for (coef, ang, mult) in args {
                xndot += coef * ang.sin();
                xnddt += mult * coef * ang.cos();
            }
            (xndot, xnddt * xldot)
        }
    }
}

fn eval_periodics(zm: f64, ze: f64, p: &[f64; 12]) -> (f64, f64, f64, f64, f64) {
    let zf = zm + 2.0 * ze * zm.sin();
    let sinzf = zf.sin();
    let f2 = 0.5 * sinzf * sinzf - 0.25;
    let f3 = -0.5 * sinzf * zf.cos();
    (
        p[0] * f2 + p[1] * f3,
        p[2] * f2 + p[3] * f3,
        p[4] * f2 + p[5] * f3 + p[6] * sinzf,
        p[7] * f2 + p[8] * f3 + p[9] * sinzf,
        p[10] * f2 + p[11] * f3,
    )
}

#[allow(clippy::too_many_arguments)]
fn lunar_solar_terms(
    cc: f64,
    ze: f64,
    zn: f64,
    zcosg: f64,
    zsing: f64,
    zcosi: f64,
    zsini: f64,
    zcosh: f64,
    zsinh: f64,
    ecco: f64,
    emsq: f64,
    rtemsq: f64,
    inclo: f64,
    sinim: f64,
    cosim: f64,
    sinomm: f64,
    cosomm: f64,
    no_unkozai: f64,
) -> ([f64; 5], [f64; 12]) {
    let a1 = zcosg * zcosh + zsing * zcosi * zsinh;
    let a3 = -zsing * zcosh + zcosg * zcosi * zsinh;
    let a7 = -zcosg * zsinh + zsing * zcosi * zcosh;
    let a8 = zsing * zsini;
    let a9 = zsing * zsinh + zcosg * zcosi * zcosh;
    let a10 = zcosg * zsini;
    let a2 = cosim * a7 + sinim * a8;
    let a4 = cosim * a9 + sinim * a10;
    let a5 = -sinim * a7 + cosim * a8;
    let a6 = -sinim * a9 + cosim * a10;

    let x1 = a1 * cosomm + a2 * sinomm;
    let x2 = a3 * cosomm + a4 * sinomm;
    let x3 = -a1 * sinomm + a2 * cosomm;
    let x4 = -a3 * sinomm + a4 * cosomm;
    let (x5, x6, x7, x8) = (a5 * sinomm, a6 * sinomm, a5 * cosomm, a6 * cosomm);

    let z31 = 12.0 * x1 * x1 - 3.0 * x3 * x3;
    let z32 = 24.0 * x1 * x2 - 6.0 * x3 * x4;
    let z33 = 12.0 * x2 * x2 - 3.0 * x4 * x4;
    let z1 = 2.0 * (3.0 * (a1 * a1 + a2 * a2) + z31 * emsq) + (1.0 - emsq) * z31;
    let z2 = 2.0 * (6.0 * (a1 * a3 + a2 * a4) + z32 * emsq) + (1.0 - emsq) * z32;
    let z3 = 2.0 * (3.0 * (a3 * a3 + a4 * a4) + z33 * emsq) + (1.0 - emsq) * z33;
    let z11 = -6.0 * a1 * a5 + emsq * (-24.0 * x1 * x7 - 6.0 * x3 * x5);
    let z12 = -6.0 * (a1 * a6 + a3 * a5)
        + emsq * (-24.0 * (x2 * x7 + x1 * x8) - 6.0 * (x3 * x6 + x4 * x5));
    let z13 = -6.0 * a3 * a6 + emsq * (-24.0 * x2 * x8 - 6.0 * x4 * x6);
    let z21 = 6.0 * a2 * a5 + emsq * (24.0 * x1 * x5 - 6.0 * x3 * x7);
    let z22 =
        6.0 * (a4 * a5 + a2 * a6) + emsq * (24.0 * (x2 * x5 + x1 * x6) - 6.0 * (x4 * x7 + x3 * x8));
    let z23 = 6.0 * a4 * a6 + emsq * (24.0 * x2 * x6 - 6.0 * x4 * x8);

    let s3 = cc / no_unkozai;
    let s2 = -0.5 * s3 / rtemsq;
    let s4 = s3 * rtemsq;
    let s1 = -15.0 * ecco * s4;
    let s5 = x1 * x3 + x2 * x4;
    let s6 = x2 * x3 + x1 * x4;
    let s7 = x2 * x4 - x1 * x3;

    let sh = if !(0.052359877..=(PI - 0.052359877)).contains(&inclo) {
        0.0
    } else {
        -zn * s2 * (z21 + z23) / sinim
    };
    let sec = [
        s1 * zn * s5,
        s2 * zn * (z11 + z13),
        -zn * s3 * (z1 + z3 - 14.0 - 6.0 * emsq),
        s4 * zn * (z31 + z33 - 6.0),
        sh,
    ];
    let per = [
        2.0 * s1 * s6,
        -2.0 * s1 * s7,
        2.0 * s2 * z12,
        2.0 * s2 * (z13 - z11),
        -2.0 * s3 * z2,
        -2.0 * s3 * (z3 - z1),
        -2.0 * s3 * (-21.0 - 9.0 * emsq) * ze,
        2.0 * s4 * z32,
        2.0 * s4 * (z33 - z31),
        -18.0 * s4 * ze,
        -2.0 * s2 * z22,
        -2.0 * s2 * (z23 - z21),
    ];
    (sec, per)
}

#[allow(clippy::too_many_arguments)]
fn init_resonance(
    irez: u8,
    ecco: f64,
    emsq: f64,
    sinim: f64,
    cosim: f64,
    argpo: f64,
    nodeo: f64,
    mo: f64,
    gsto: f64,
    no_unkozai: f64,
    mdot: f64,
    xpidot: f64,
    nodedot: f64,
    dmdt: f64,
    domdt: f64,
    dnodt: f64,
) -> ([f64; 10], [f64; 3], f64, f64) {
    let aonv = (no_unkozai / XKE).powf(2.0 / 3.0);
    if irez == 1 {
        let f220 = 0.75 * (1.0 + 2.0 * cosim + cosim * cosim);
        let f311 = 0.9375 * sinim * sinim * (1.0 + 3.0 * cosim) - 0.75 * (1.0 + cosim);
        let f330 = 1.875 * (1.0 + cosim).powi(3);
        let g200 = 1.0 + emsq * (-2.5 + 0.8125 * emsq);
        let g310 = 1.0 + 2.0 * emsq;
        let g300 = 1.0 + emsq * (-6.0 + 6.60937 * emsq);
        let base = 3.0 * no_unkozai * no_unkozai * aonv * aonv;
        let del = [
            base * f311 * g310 * 2.1460748e-6 * aonv * aonv,
            2.0 * base * f220 * g200 * 1.7891679e-6,
            3.0 * base * f330 * g300 * 2.2123015e-7 * aonv,
        ];
        let xlamo = normalize_2pi(mo + nodeo + argpo - gsto);
        let xfact = mdot + xpidot - RPTIM + dmdt + domdt + dnodt - no_unkozai;
        ([0.0; 10], del, xfact, xlamo)
    } else if irez == 2 {
        let cosisq = cosim * cosim;
        let (emo, emsqo) = (ecco, emsq);
        let f220 = 0.75 * (1.0 + 2.0 * cosim + cosisq);
        let f221 = 1.5 * sinim * sinim;
        let f321 = 1.875 * sinim * (1.0 - 2.0 * cosim - 3.0 * cosisq);
        let f322 = -1.875 * sinim * (1.0 + 2.0 * cosim - 3.0 * cosisq);
        let f441 = 35.0 * sinim * sinim * f220;
        let f442 = 39.3750 * sinim.powi(4);
        let f522 = 9.84375
            * sinim
            * (sinim * sinim * (1.0 - 2.0 * cosim - 5.0 * cosisq)
                + 0.33333333 * (-2.0 + 4.0 * cosim + 6.0 * cosisq));
        let f523 = sinim
            * (4.92187512 * sinim * sinim * (-2.0 - 4.0 * cosim + 10.0 * cosisq)
                + 6.56250012 * (1.0 + 2.0 * cosim - 3.0 * cosisq));
        let f542 =
            29.53125 * sinim * (2.0 - 8.0 * cosim + cosisq * (-12.0 + 8.0 * cosim + 10.0 * cosisq));
        let f543 =
            29.53125 * sinim * (-2.0 - 8.0 * cosim + cosisq * (12.0 + 8.0 * cosim - 10.0 * cosisq));
        let g201 = -0.306 - (emo - 0.64) * 0.440;
        let (g211, g310, g322, g410, g422, g520) = if emo <= 0.65 {
            (
                3.616 - 13.247 * emo + 16.29 * emsqo,
                -19.302 + 117.39 * emo - 228.419 * emsqo + 156.591 * emsqo * emo,
                -18.9068 + 109.7927 * emo - 214.6334 * emsqo + 146.5816 * emsqo * emo,
                -41.122 + 242.694 * emo - 471.094 * emsqo + 313.953 * emsqo * emo,
                -146.407 + 841.88 * emo - 1629.014 * emsqo + 1083.435 * emsqo * emo,
                -532.114 + 3017.977 * emo - 5740.032 * emsqo + 3708.276 * emsqo * emo,
            )
        } else {
            (
                -72.099 + 331.819 * emo - 508.738 * emsqo + 266.724 * emsqo * emo,
                -346.844 + 1582.851 * emo - 2415.925 * emsqo + 1246.113 * emsqo * emo,
                -342.585 + 1554.908 * emo - 2366.899 * emsqo + 1215.972 * emsqo * emo,
                -1052.797 + 4758.686 * emo - 7193.992 * emsqo + 3651.957 * emsqo * emo,
                -3581.69 + 16178.11 * emo - 24462.77 * emsqo + 12422.52 * emsqo * emo,
                1464.74 - 4664.75 * emo + 3763.64 * emsqo,
            )
        };
        let (g533, g521, g532) = if emo < 0.7 {
            (
                -919.2277 + 4988.61 * emo - 9064.77 * emsqo + 5542.21 * emsqo * emo,
                -822.71072 + 4568.6173 * emo - 8491.4146 * emsqo + 5337.524 * emsqo * emo,
                -853.666 + 4690.25 * emo - 8624.77 * emsqo + 5341.4 * emsqo * emo,
            )
        } else {
            (
                -37995.78 + 161616.52 * emo - 229838.2 * emsqo + 109377.94 * emsqo * emo,
                -51752.104 + 218913.95 * emo - 309468.16 * emsqo + 146349.42 * emsqo * emo,
                -40023.88 + 170470.89 * emo - 242699.48 * emsqo + 115605.82 * emsqo * emo,
            )
        };
        let temp = no_unkozai * no_unkozai * aonv * aonv * aonv;
        let t2 = temp * 1.7891679e-6;
        let t3 = temp * aonv * 3.7393792e-7;
        let t4 = temp * aonv * aonv * 7.3636953e-9;
        let t5 = temp * aonv * aonv * aonv * 1.1428639e-7;
        let t54 = temp * aonv * aonv * aonv * 2.1765803e-9;
        let res = [
            t2 * f220 * g201,
            t2 * f221 * g211,
            t3 * f321 * g310,
            t3 * f322 * g322,
            t4 * f441 * g410,
            t4 * f442 * g422,
            t5 * f522 * g520,
            t5 * f523 * g532,
            t54 * f542 * g521,
            t54 * f543 * g533,
        ];
        let xlamo = normalize_2pi(mo + nodeo + nodeo - gsto - gsto);
        let xfact = mdot + dmdt + 2.0 * (nodedot + dnodt - RPTIM) - no_unkozai;
        (res, [0.0; 3], xfact, xlamo)
    } else {
        ([0.0; 10], [0.0; 3], 0.0, 0.0)
    }
}
