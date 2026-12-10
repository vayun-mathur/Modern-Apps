use crate::*;
use std::os::unix::io::FromRawFd;

/// Result codes of the descriptor open (see `PdfNative.openDocumentFd`).
/// A positive value is a document handle; zero is a plain failure; the
/// negative values carry the classification Kotlin needs to pick between the
/// password prompt and the viewer's error state, all from the one attempt.
pub(crate) const FD_OPEN_NEEDS_PASSWORD: i64 = -1;
pub(crate) const FD_OPEN_UNSUPPORTED: i64 = -2;
pub(crate) const FD_OPEN_NOT_PDF: i64 = -3;

/// True if `bytes` begins like a real PDF (header in the first 1024 bytes).
fn bytes_look_like_pdf(bytes: &[u8]) -> bool {
    let head = &bytes[..bytes.len().min(1024)];
    head.windows(5).any(|w| w == b"%PDF-")
}

/// Open `bytes` with `password`, classifying a failure in the same pass:
/// handle, [`FD_OPEN_NEEDS_PASSWORD`], [`FD_OPEN_UNSUPPORTED`],
/// [`FD_OPEN_NOT_PDF`], or 0. No size ceiling applies on this path — the
/// bytes are a memory map, not a materialised copy, so there is no heap
/// cliff for a cap to guard (the byte[] JNI path keeps its own).
pub(crate) fn open_from_bytes(bytes: &[u8], password: &[u8]) -> i64 {
    let handle = open_document_unbounded(bytes, password);
    if handle != 0 {
        return handle;
    }
    match pdf_password_state_unbounded(bytes) {
        1 => FD_OPEN_NEEDS_PASSWORD,
        2 => FD_OPEN_UNSUPPORTED,
        _ if !bytes_look_like_pdf(bytes) => FD_OPEN_NOT_PDF,
        _ => 0,
    }
}

/// Run `f` over the bytes behind the owned descriptor `fd`.
///
/// Ownership contract (the JNI boundary states it for Kotlin): a descriptor
/// `>= 0` handed here is owned by native from that moment and is closed
/// exactly once, on every outcome — success, refusal, or panic unwind —
/// because the `File` below is its sole owner and drops unconditionally.
/// A negative descriptor is not a descriptor at all: nothing is closed and
/// `None` comes back.
///
/// The map lives only for the `f` call. `Document` owns every object it
/// parses, so the registry never borrows the mapping and it is unmapped
/// (and the descriptor closed) before the caller regains control.
fn with_mapped_fd<R>(fd: std::os::unix::io::RawFd, f: impl FnOnce(&[u8]) -> R) -> Option<R> {
    if fd < 0 {
        return None;
    }
    // SAFETY: the JNI contract above makes this descriptor exclusively ours;
    // `File::from_raw_fd` is the standard way to take that ownership so the
    // close-exactly-once rule is the type system's, not a manual `close`.
    let file = unsafe { std::fs::File::from_raw_fd(fd) };
    let meta = file.metadata().ok()?;
    if meta.is_file() {
        let len = meta.len();
        if len == 0 {
            return Some(f(&[]));
        }
        // SAFETY: read-only map of a provider document that is not truncated
        // while this synchronous parse runs; the mapped range is the file's
        // current length and the map never outlives this call (see above).
        if let Ok(mmap) = unsafe { memmap2::Mmap::map(&file) } {
            return Some(f(&mmap));
        }
    }
    // Non-regular descriptors (pipes / sockets from ContentProvider.openPipeHelper)
    // report st_size == 0 and cannot be mmap'd, and some virtual/FUSE filesystems
    // refuse mmap. Stream them into a bounded buffer instead of misclassifying them
    // as empty or failing outright.
    use std::io::Read;
    let cap = crate::registry::MAX_PDF_BYTES as u64;
    let mut buf = Vec::new();
    let read_res = file.take(cap + 1).read_to_end(&mut buf);
    if read_res.is_err() || buf.len() > crate::registry::MAX_PDF_BYTES {
        return None;
    }
    Some(f(&buf))
}

/// `openDocumentFd` core: mmap the owned descriptor and open from it.
pub(crate) fn open_document_fd(fd: i32, password: &[u8]) -> i64 {
    with_mapped_fd(fd, |bytes| open_from_bytes(bytes, password)).unwrap_or(0)
}

/// `pdfPasswordStateFd` core: encryption state of the mapped bytes.
pub(crate) fn pdf_password_state_fd(fd: i32) -> i32 {
    with_mapped_fd(fd, pdf_password_state_unbounded).unwrap_or(0)
}

/// `appendPdfFd` core: append the mapped document behind a live handle.
pub(crate) fn append_pdf_fd(handle: i64, fd: i32) -> i32 {
    with_mapped_fd(fd, |bytes| append_pdf(handle, bytes)).unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use std::os::unix::io::IntoRawFd;

    fn minimal_pdf() -> Vec<u8> {
        let content = "BT /F1 24 Tf 100 700 Td (Hello) Tj ET";
        let objs = [
            "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_string(),
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R \
             /Resources << /Font << /F1 5 0 R >> >> >>"
                .to_string(),
            format!("<< /Length {} >>\nstream\n{content}\nendstream", content.len()),
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".to_string(),
        ];
        let mut out = Vec::from(&b"%PDF-1.4\n"[..]);
        let mut offsets = Vec::new();
        for (i, body) in objs.iter().enumerate() {
            offsets.push(out.len());
            out.extend_from_slice(format!("{} 0 obj\n{body}\nendobj\n", i + 1).as_bytes());
        }
        let xref = out.len();
        out.extend_from_slice(
            format!("xref\n0 {}\n0000000000 65535 f \n", objs.len() + 1).as_bytes(),
        );
        for off in &offsets {
            out.extend_from_slice(format!("{off:010} 00000 n \n").as_bytes());
        }
        out.extend_from_slice(
            format!(
                "trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF",
                objs.len() + 1
            )
            .as_bytes(),
        );
        out
    }

    fn fd_for(bytes: &[u8], name: &str) -> i32 {
        let path = std::env::temp_dir().join(name);
        let mut file = std::fs::File::create(&path).expect("create temp pdf");
        file.write_all(bytes).expect("write temp pdf");
        drop(file);
        std::fs::File::open(&path).expect("reopen temp pdf").into_raw_fd()
    }

    fn fd_is_closed(fd: i32) -> bool {
        std::fs::read_link(format!("/proc/self/fd/{fd}")).is_err()
    }

    #[test]
    fn fd_open_opens_and_closes_exactly_once() {
        let fd = fd_for(&minimal_pdf(), "pdf-render-fd-open-test.pdf");
        let handle = open_document_fd(fd, &[]);
        assert!(handle > 0, "fd open must produce a handle");
        assert!(fd_is_closed(fd), "native must close the handed-off fd");
        assert_eq!(page_count(handle), 1);
        close_document(handle);
    }

    #[test]
    fn fd_open_classifies_garbage_as_not_pdf() {
        let fd = fd_for(b"hello, not a pdf", "pdf-render-fd-garbage-test.pdf");
        assert_eq!(open_document_fd(fd, &[]), FD_OPEN_NOT_PDF);
        assert!(fd_is_closed(fd));
    }

    #[test]
    fn negative_fd_is_refused_without_a_close() {
        assert_eq!(open_document_fd(-1, &[]), 0);
        assert_eq!(pdf_password_state_fd(-1), 0);
        assert_eq!(append_pdf_fd(0, -1), 0);
    }

    #[test]
    fn fd_password_state_of_plain_pdf_is_zero() {
        let fd = fd_for(&minimal_pdf(), "pdf-render-fd-state-test.pdf");
        assert_eq!(pdf_password_state_fd(fd), 0);
        assert!(fd_is_closed(fd));
    }

    #[test]
    fn fd_open_reads_non_regular_pipe_descriptor() {
        let (mut writer, reader) = std::os::unix::net::UnixStream::pair().expect("socketpair");
        let pdf = minimal_pdf();
        let writer_thread = std::thread::spawn(move || {
            writer.write_all(&pdf).expect("write pdf to stream");
            drop(writer);
        });
        let fd = reader.into_raw_fd();
        let handle = open_document_fd(fd, &[]);
        writer_thread.join().expect("writer thread");
        assert!(
            handle > 0,
            "pipe-backed descriptor must open instead of returning FD_OPEN_NOT_PDF ({handle})"
        );
        assert!(fd_is_closed(fd), "native must still close the handed-off pipe fd");
        assert_eq!(page_count(handle), 1);
        close_document(handle);
    }
}
