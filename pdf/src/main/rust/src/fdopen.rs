use crate::*;
use std::io::Read;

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
/// [`FD_OPEN_NOT_PDF`], or 0.
pub(crate) fn open_from_bytes(bytes: &[u8], password: &[u8]) -> i64 {
    let handle = open_document_pw(bytes, password);
    if handle != 0 {
        return handle;
    }
    match pdf_password_state(bytes) {
        1 => FD_OPEN_NEEDS_PASSWORD,
        2 => FD_OPEN_UNSUPPORTED,
        _ if !bytes_look_like_pdf(bytes) => FD_OPEN_NOT_PDF,
        _ => 0,
    }
}

/// Stream the owned `file` into a bounded `Vec<u8>` (at most [`MAX_PDF_BYTES`]).
///
/// Ownership contract: `file` is exclusively owned by native and dropped
/// unconditionally on every outcome — success, refusal, or panic unwind — so
/// the underlying descriptor is closed exactly once.
///
/// Streaming via `File::read` / `take(MAX_PDF_BYTES + 1)` handles regular
/// files, pipes/sockets from `ContentProvider.openPipeHelper`, and virtual/FUSE
/// filesystems uniformly with zero `unsafe`: an oversized file returns `None`
/// cleanly, and concurrent external truncation produces a short read instead of
/// `SIGBUS`.
fn read_bounded_file(file: std::fs::File) -> Option<Vec<u8>> {
    let cap = crate::registry::MAX_PDF_BYTES as u64;
    if let Ok(meta) = file.metadata() {
        if meta.is_file() && meta.len() > cap {
            return None;
        }
    }
    let mut buf = Vec::new();
    file.take(cap + 1).read_to_end(&mut buf).ok()?;
    if buf.len() > crate::registry::MAX_PDF_BYTES {
        return None;
    }
    Some(buf)
}

/// `openDocumentFd` core: read the owned file within `MAX_PDF_BYTES` and open from it.
pub(crate) fn open_document_file(file: std::fs::File, password: &[u8]) -> i64 {
    read_bounded_file(file).map_or(0, |bytes| open_from_bytes(&bytes, password))
}

/// `pdfPasswordStateFd` core: encryption state of the streamed bytes.
pub(crate) fn pdf_password_state_file(file: std::fs::File) -> i32 {
    read_bounded_file(file).map_or(0, |bytes| pdf_password_state(&bytes))
}

/// `appendPdfFd` core: append the streamed document behind a live handle.
pub(crate) fn append_pdf_file(handle: i64, file: std::fs::File) -> i32 {
    read_bounded_file(file).map_or(0, |bytes| append_pdf(handle, &bytes))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use std::os::fd::OwnedFd;
    use std::os::unix::io::AsRawFd;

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

    fn file_for(bytes: &[u8], name: &str) -> std::fs::File {
        let path = std::env::temp_dir().join(name);
        let mut file = std::fs::File::create(&path).expect("create temp pdf");
        file.write_all(bytes).expect("write temp pdf");
        drop(file);
        std::fs::File::open(&path).expect("reopen temp pdf")
    }

    fn fd_target(fd: i32) -> Option<std::path::PathBuf> {
        std::fs::read_link(format!("/proc/self/fd/{fd}")).ok()
    }

    fn fd_was_closed(fd: i32, before: &Option<std::path::PathBuf>) -> bool {
        match fd_target(fd) {
            None => true,
            // Parallel tests can reuse the closed fd number immediately; a
            // different link target proves our descriptor was closed.
            Some(after) => before.as_ref() != Some(&after),
        }
    }

    #[test]
    fn fd_open_opens_and_closes_exactly_once() {
        let file = file_for(&minimal_pdf(), "pdf-render-fd-open-test.pdf");
        let raw = file.as_raw_fd();
        let before = fd_target(raw);
        let handle = open_document_file(file, &[]);
        assert!(handle > 0, "fd open must produce a handle");
        assert!(fd_was_closed(raw, &before), "native must close the handed-off fd");
        assert_eq!(page_count(handle), 1);
        close_document(handle);
    }

    #[test]
    fn fd_open_classifies_garbage_as_not_pdf() {
        let file = file_for(b"hello, not a pdf", "pdf-render-fd-garbage-test.pdf");
        let raw = file.as_raw_fd();
        let before = fd_target(raw);
        assert_eq!(open_document_file(file, &[]), FD_OPEN_NOT_PDF);
        assert!(fd_was_closed(raw, &before));
    }

    #[test]
    fn fd_open_classifies_empty_file_as_not_pdf() {
        let file = file_for(&[], "pdf-render-fd-empty-test.pdf");
        let raw = file.as_raw_fd();
        let before = fd_target(raw);
        assert_eq!(open_document_file(file, &[]), FD_OPEN_NOT_PDF);
        assert!(fd_was_closed(raw, &before));
    }

    #[test]
    fn fd_open_refuses_oversized_file_cleanly() {
        let path = std::env::temp_dir().join("pdf-render-fd-oversized-test.pdf");
        let f = std::fs::File::create(&path).expect("create oversized temp");
        f.set_len(crate::registry::MAX_PDF_BYTES as u64 + 1).expect("set_len");
        drop(f);
        let file = std::fs::File::open(&path).expect("reopen oversized temp");
        let raw = file.as_raw_fd();
        let before = fd_target(raw);
        assert_eq!(open_document_file(file, &[]), 0);
        assert!(fd_was_closed(raw, &before));
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn negative_fd_is_refused_without_a_close() {
        assert!(crate::jni_bindings::dup_raw_fd(-1).is_none());
    }

    #[test]
    fn fd_password_state_of_plain_pdf_is_zero() {
        let file = file_for(&minimal_pdf(), "pdf-render-fd-state-test.pdf");
        let raw = file.as_raw_fd();
        let before = fd_target(raw);
        assert_eq!(pdf_password_state_file(file), 0);
        assert!(fd_was_closed(raw, &before));
    }

    #[test]
    fn fd_open_reads_non_regular_pipe_descriptor() {
        let (mut writer, reader) = std::os::unix::net::UnixStream::pair().expect("socketpair");
        let pdf = minimal_pdf();
        let writer_thread = std::thread::spawn(move || {
            writer.write_all(&pdf).expect("write pdf to stream");
            drop(writer);
        });
        let file = std::fs::File::from(OwnedFd::from(reader));
        let raw = file.as_raw_fd();
        let before = fd_target(raw);
        let handle = open_document_file(file, &[]);
        writer_thread.join().expect("writer thread");
        assert!(
            handle > 0,
            "pipe-backed descriptor must open instead of returning FD_OPEN_NOT_PDF ({handle})"
        );
        assert!(fd_was_closed(raw, &before), "native must still close the handed-off pipe fd");
        assert_eq!(page_count(handle), 1);
        close_document(handle);
    }
}
