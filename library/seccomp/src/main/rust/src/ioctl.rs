#![forbid(unsafe_code)]
//! Linux `ioctl(2)` command filtering rules for the `App` profile.
//!
//! Linux `sys_ioctl(unsigned int fd, unsigned int cmd, unsigned long arg)` inspects
//! the low 32 bits of `cmd` (`seccomp_data.args[1]` low word):
//! - bits `0..=7`: `_IOC_NR`
//! - bits `8..=15`: `_IOC_TYPE` (magic byte)
//! - bits `16..=29`: `_IOC_SIZE`
//! - bits `30..=31`: `_IOC_DIR`
//!
//! C callers on 64-bit ABIs may sign-extend negative `int` request codes (such as
//! `_IOWR(...)`) into the upper 32 bits of `args[1]`, so seccomp rules always load
//! the low 32 bits only — matching kernel truncation and also blocking upper-32-bit
//! smuggling of exact commands like `TIOCSTI`.

use crate::bpf::FixedBuf;
use crate::policy::PolicyFlags;

/// Bitmask extracting `_IOC_TYPE` (bits `8..=15`) from a Linux `ioctl` request code.
pub const IOCTL_TYPE_MASK: u32 = 0x0000_FF00;

/// Bitmask extracting `(_IOC_TYPE << 8) | _IOC_NR` (low 16 bits) from a Linux `ioctl` code.
pub const IOCTL_CMD16_MASK: u32 = 0x0000_FFFF;

/// Shifted `_IOC_TYPE` for Android Binder ioctls (`'b' << 8`, `<linux/android/binder.h>`).
pub const IOCTL_BINDER_TYPE_SHIFTED: u32 = (b'b' as u32) << 8;

// ---- Exact 32-bit `ioctl` commands always denied (`ENOTTY`) in the `App` profile ----

/// `FIBMAP` (`_IO(0x00, 1)`, `<linux/fs.h>`): raw filesystem block mapping.
pub const IOCTL_FIBMAP: u32 = 0x0000_0001;
/// `FIGETBSZ` (`_IO(0x00, 2)`, `<linux/fs.h>`): raw filesystem block size query.
pub const IOCTL_FIGETBSZ: u32 = 0x0000_0002;
/// `TIOCSTI` (`0x5412`, `<asm-generic/ioctls.h>`): TTY input injection (sandbox escape).
pub const IOCTL_TIOCSTI: u32 = 0x0000_5412;
/// `TIOCLINUX` (`0x541C`, `<asm-generic/ioctls.h>`): Linux virtual console selection/injection.
pub const IOCTL_TIOCLINUX: u32 = 0x0000_541C;

/// Exact low-32-bit `ioctl` commands always denied with `SECCOMP_RET_ERRNO(ENOTTY)`
/// in the `App` profile.
pub const APP_DENIED_EXACT_IOCTLS: &[u32] =
    &[IOCTL_FIBMAP, IOCTL_FIGETBSZ, IOCTL_TIOCSTI, IOCTL_TIOCLINUX];

// ---- Capability-gated `(type << 8) | nr` ranges in the `App` profile ----

/// Inclusive start of Linux `TUN*` ioctl `(type << 8) | nr` range (`TUNSETNOCSUM`, `'T'` 200).
pub const IOCTL_TUN_CMD16_LO: u32 = 0x54C8;
/// Inclusive end of Linux `TUN*` ioctl `(type << 8) | nr` range (`'T'` 229, covers all `TUN*`).
pub const IOCTL_TUN_CMD16_HI: u32 = 0x54E5;

/// Inclusive `(type << 8) | nr` range for `USBDEVFS` (`'U'`, `0x55`, `<linux/usbdevice_fs.h>`).
pub const IOCTL_USBDEVFS_CMD16_RANGE: (u32, u32) = (0x5500, 0x55FF);

/// Inclusive `(type << 8) | nr` range for V4L2 `VIDIOC_*` (`'V'`, `0x56`, `<linux/videodev2.h>`).
pub const IOCTL_VIDIOC_CMD16_RANGE: (u32, u32) = (0x5600, 0x56FF);

// ---- Always-denied `(type << 8) | nr` ranges in the `App` profile ----

/// Floppy disk `FD*` (`0x02`, `<linux/fd.h>`).
const RANGE_FLOPPY: (u32, u32) = (0x0200, 0x02FF);
/// Raw block device `BLK*` (`0x12`, `<linux/fs.h>`).
const RANGE_BLK: (u32, u32) = (0x1200, 0x12FF);
/// Raw SCSI generic `SG_*` (`0x22`, `<scsi/sg.h>`).
const RANGE_SG: (u32, u32) = (0x2200, 0x22FF);
/// Loopback block device `LOOP_*` (`0x4C`, `<linux/loop.h>`).
const RANGE_LOOP: (u32, u32) = (0x4C00, 0x4CFF);
/// Optical drive `CDROM*` (`0x53`, `<linux/cdrom.h>`).
const RANGE_CDROM: (u32, u32) = (0x5300, 0x53FF);
/// `EXT4_IOC_SHUTDOWN` / `F2FS_IOC_SHUTDOWN` (`_IOR('X', 125, __u32)` = `0x8004_587D`).
const RANGE_FS_SHUTDOWN: (u32, u32) = (0x587D, 0x587D);
/// Dangerous `'f'` (`0x66`) filesystem/ext4/fscrypt admin ioctls:
/// - `0x6602`: `FS_IOC_SETFLAGS` (`0x4008_6602` / `0x4004_6602`)
/// - `0x6603..=0x6609`, `0x660C`, `0x660F..=0x6612`, `0x6628..=0x662C`: all `'f'` `EXT4_IOC_*`
/// - `0x660B`: `FS_IOC_FIEMAP` (`0xC020_660B`)
/// - `0x6613..=0x661B`: `fscrypt` encryption policy/key admin (`FS_IOC_*_ENCRYPTION_*`)
///
/// Explicitly preserves `FS_IOC_GETFLAGS` (`0x6601`) and fs-verity ioctls
/// (`FS_IOC_ENABLE_VERITY` `0x6685`, `FS_IOC_MEASURE_VERITY` `0x6686`,
/// `FS_IOC_READ_VERITY_METADATA` `0x6687`) used by Android runtime / APK verification.
const RANGE_FS_EXT4_ADMIN: (u32, u32) = (0x6602, 0x662C);
/// Point-to-Point Protocol `PPPIOC*` (`'t'`, `0x74`, `<linux/ppp-ioctl.h>`).
const RANGE_PPP: (u32, u32) = (0x7400, 0x74FF);
/// KVM (`0xAE`, `<linux/kvm.h>`) and vhost (`0xAF`, `<linux/vhost.h>`) virtualization.
const RANGE_KVM_VHOST: (u32, u32) = (0xAE00, 0xAFFF);
/// F2FS admin ioctls `F2FS_IOC_GARBAGE_COLLECT` (`0xF506`) .. `F2FS_IOC_GARBAGE_COLLECT_RANGE` (`0xF50B`).
///
/// Explicitly preserves Android `libsqlite.so`'s F2FS feature probe (`F2FS_IOC_GET_FEATURES`
/// `0x8004_F50C`) and batch atomic-write ioctls (`F2FS_IOC_{START,COMMIT,ABORT}_ATOMIC_WRITE`
/// `0xF501`/`0xF502`/`0xF505`, `F2FS_IOC_START_ATOMIC_REPLACE` `0xF519`).
const RANGE_F2FS_ADMIN_LO: (u32, u32) = (0xF506, 0xF50B);
/// F2FS admin ioctls `F2FS_IOC_SET_PIN_FILE` (`0xF50D`) .. `F2FS_IOC_COMPRESS_FILE` (`0xF518`)
/// (includes `F2FS_IOC_RESIZE_FS` `0xF510` and `F2FS_IOC_SEC_TRIM_FILE` `0xF514`).
const RANGE_F2FS_ADMIN_MID: (u32, u32) = (0xF50D, 0xF518);
/// Higher/unlisted F2FS admin ioctls (`0xF51A..=0xF5FF`).
const RANGE_F2FS_ADMIN_HI: (u32, u32) = (0xF51A, 0xF5FF);
/// Device-mapper `DM_*` (`0xFD`, `<linux/dm-ioctl.h>`).
const RANGE_DM: (u32, u32) = (0xFD00, 0xFDFF);

/// Build the sorted, coalesced stack list of inclusive `(cmd & 0xFFFF)` ranges denied with
/// `SECCOMP_RET_ERRNO(ENOTTY)` by the `App` profile for `flags`.
#[must_use]
pub(crate) fn app_denied_cmd16_ranges_buf(flags: PolicyFlags) -> FixedBuf<(u32, u32), 16> {
    let mut raw: FixedBuf<(u32, u32), 16> = FixedBuf::new((0, 0));
    let _ = raw.push(RANGE_FLOPPY);
    let _ = raw.push(RANGE_BLK);
    let _ = raw.push(RANGE_SG);
    let _ = raw.push(RANGE_LOOP);
    let _ = raw.push(RANGE_CDROM);
    if !flags.allows_vpn() {
        let _ = raw.push((IOCTL_TUN_CMD16_LO, IOCTL_TUN_CMD16_HI));
    }
    if !flags.allows_usb() {
        let _ = raw.push(IOCTL_USBDEVFS_CMD16_RANGE);
    }
    if !flags.allows_camera() {
        let _ = raw.push(IOCTL_VIDIOC_CMD16_RANGE);
    }
    let _ = raw.push(RANGE_FS_SHUTDOWN);
    let _ = raw.push(RANGE_FS_EXT4_ADMIN);
    let _ = raw.push(RANGE_PPP);
    let _ = raw.push(RANGE_KVM_VHOST);
    let _ = raw.push(RANGE_F2FS_ADMIN_LO);
    let _ = raw.push(RANGE_F2FS_ADMIN_MID);
    let _ = raw.push(RANGE_F2FS_ADMIN_HI);
    let _ = raw.push(RANGE_DM);

    let mut coalesced: FixedBuf<(u32, u32), 16> = FixedBuf::new((0, 0));
    for &(lo, hi) in raw.as_slice() {
        match coalesced.last_mut() {
            Some((_, prev_hi)) if lo <= prev_hi.saturating_add(1) => {
                if hi > *prev_hi {
                    *prev_hi = hi;
                }
            }
            _ => {
                let _ = coalesced.push((lo, hi));
            }
        }
    }
    coalesced
}

/// Build the sorted, coalesced list of inclusive `(cmd & 0xFFFF)` ranges denied with
/// `SECCOMP_RET_ERRNO(ENOTTY)` by the `App` profile for `flags`.
///
/// Leaves all Android `SoC` GPU drivers (`DRM` `0x64`, `KGSL` `0x09`, `Mali` `0x80`/`0x82`,
/// `PowerVR` `0x67`), `Binder`/`dma-buf` (`0x62`), `ashmem` (`0x77`), `sync` (`0x3E`),
/// `UFFDIO` (`0xAA`), `SIOC*` (`0x89`), benign TTY (`0x5401..=0x5460` excluding
/// `TIOCSTI`/`TIOCLINUX`), `FS_IOC_GETFLAGS`, `FS_IOC_*_VERITY*`, and Android `libsqlite.so`
/// F2FS feature-probe/atomic-write ioctls unconditionally allowed.
#[cfg(not(all(target_os = "android", not(test))))]
#[must_use]
pub fn app_denied_cmd16_ranges(flags: PolicyFlags) -> Vec<(u32, u32)> {
    app_denied_cmd16_ranges_buf(flags).as_slice().to_vec()
}

/// Reference oracle matching the compiled `App` profile `ioctl` BPF filter for `cmd` (low 32 bits).
#[must_use]
pub fn is_app_ioctl_allowed(cmd: u32, flags: PolicyFlags) -> bool {
    if APP_DENIED_EXACT_IOCTLS.contains(&cmd) {
        return false;
    }
    let cmd16 = cmd & IOCTL_CMD16_MASK;
    !app_denied_cmd16_ranges_buf(flags)
        .as_slice()
        .iter()
        .any(|&(lo, hi)| cmd16 >= lo && cmd16 <= hi)
}
