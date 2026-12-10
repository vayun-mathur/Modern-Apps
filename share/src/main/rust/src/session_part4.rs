#[cfg(test)]
mod tests2 {
    use super::*;

    #[test]
    fn a_truncated_send_does_not_complete() {
        // Fewer bytes than announced means no FLAG_LAST went out, so the peer is still
        // waiting: reporting success here would be a lie the UI cannot walk back.
        let (mut sender, mut receiver) = connected_pair();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "short.bin".to_string(),
            size_bytes: 4000,
            mime_type: String::new(),
            payload_id: 0,
        }]);
        sender.queue_introduction();
        settle(&mut sender, &mut receiver);
        receiver.accept(true, "");
        settle(&mut sender, &mut receiver);

        assert_eq!(sender.open_file("short.bin", 4000), 0);
        assert_eq!(sender.write_chunk(&[7u8; 100]), 0);
        sender.close_file();
        assert_eq!(sender.state, State::Transferring);
    }

    #[test]
    fn reject_fails_the_sender() {
        let (mut sender, mut receiver) = connected_pair();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "a.bin".to_string(),
            size_bytes: 1,
            mime_type: String::new(),
            payload_id: 0,
        }]);
        sender.queue_introduction();
        settle(&mut sender, &mut receiver);
        receiver.accept(false, "");
        // Drain by hand: `settle` asserts no side fails, and this one must.
        let out = receiver.outbound_drain().expect("reject frame");
        sender.feed_inbound(&out);
        assert_eq!(sender.state, State::Failed);
        assert_eq!(sender.failed_reason.as_deref(), Some("peer rejected the transfer"));
    }

    #[test]
    fn introduction_queued_before_ready_is_deferred_not_dropped() {
        let mut sender = test_session(Role::Initiator, "Alice", vec![]);
        let mut receiver = test_session(Role::Responder, "Bob", vec![]);
        // Queue while still in Connecting.
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "early.txt".to_string(),
            size_bytes: 3,
            mime_type: "text/plain".to_string(),
            payload_id: 0,
        }]);
        assert_eq!(sender.queue_introduction(), 0);
        settle(&mut sender, &mut receiver);
        assert_eq!(receiver.state, State::AwaitingAccept);
        assert_eq!(receiver.pending_files()[0].name, "early.txt");
    }

    #[test]
    fn chunked_transfer_is_keyed_by_the_announced_payload_id() {
        let (mut sender, mut receiver) = connected_pair();
        let data: Vec<u8> = (0..5000u32).map(|i| (i % 251) as u8).collect();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "a.bin".to_string(),
            size_bytes: data.len() as u64,
            mime_type: String::new(),
            payload_id: 0,
        }]);
        sender.queue_introduction();
        settle(&mut sender, &mut receiver);
        let announced = receiver.pending_files()[0].payload_id;
        receiver.accept(true, "/tmp");
        settle(&mut sender, &mut receiver);

        assert_eq!(sender.open_file("a.bin", data.len() as i64), 0);
        for chunk in data.chunks(1024) {
            assert_eq!(sender.write_chunk(chunk), 0);
        }
        sender.close_file();
        settle(&mut sender, &mut receiver);

        let records = drain_all_received(&mut receiver);
        assert!(!records.is_empty(), "nothing was queued for Kotlin");
        assert!(
            records.iter().all(|r| r.payload_id == announced),
            "payload must land under the id announced in the INTRODUCTION"
        );
        assert!(records.iter().all(|r| r.name == "a.bin"));
        assert!(records.iter().all(|r| r.total_size == data.len() as i64));
        let mut reassembled = Vec::new();
        for r in &records {
            assert_eq!(r.offset as usize, reassembled.len(), "offsets are contiguous");
            reassembled.extend_from_slice(&r.body);
        }
        assert_eq!(reassembled, data);
        assert_eq!(
            records.iter().filter(|r| r.last).count(),
            1,
            "exactly one record carries the last-chunk flag"
        );
        assert!(records.last().expect("last record").last);
        assert_eq!(receiver.state, State::Completed);
    }

    #[test]
    fn a_streamed_payload_is_never_retained_in_the_session() {
        // Constant memory: the body lives in the drain queue and nowhere else, so a
        // caller that drains as it pumps holds one chunk at a time regardless of the
        // file size. `ActiveRecv` has no body field for it to accumulate into.
        let (mut sender, mut receiver) = connected_pair();
        let data: Vec<u8> = (0..200_000u32).map(|i| (i % 253) as u8).collect();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "big.bin".to_string(),
            size_bytes: data.len() as u64,
            mime_type: String::new(),
            payload_id: 0,
        }]);
        sender.queue_introduction();
        settle(&mut sender, &mut receiver);
        receiver.accept(true, "");
        settle(&mut sender, &mut receiver);

        assert_eq!(sender.open_file("big.bin", data.len() as i64), 0);
        let mut reassembled = Vec::new();
        for chunk in data.chunks(4096) {
            assert_eq!(sender.write_chunk(chunk), 0);
            let out = sender.outbound_drain().expect("chunk frames");
            assert!(receiver.feed_inbound(&out) >= 0);
            for r in drain_all_received(&mut receiver) {
                reassembled.extend_from_slice(&r.body);
            }
            assert!(
                receiver.received_queue.is_empty(),
                "draining must empty the queue"
            );
        }
        sender.close_file();
        assert_eq!(reassembled, data);
        assert_eq!(receiver.state, State::Completed);
        assert!(receiver.drain_received().is_none());
    }

    #[test]
    fn received_record_layout_is_stable() {
        let record = ReceivedChunk {
            payload_id: 7,
            offset: 2,
            total_size: 5,
            last: true,
            name: "a.txt".to_string(),
            body: b"xyz".to_vec(),
        };
        let raw = encode_received_record(&record);
        assert_eq!(
            raw,
            [
                // version
                0x01,
                // payload_id = 7
                0, 0, 0, 0, 0, 0, 0, 7,
                // offset = 2
                0, 0, 0, 0, 0, 0, 0, 2,
                // total_size = 5
                0, 0, 0, 0, 0, 0, 0, 5,
                // flags = last
                0x01,
                // name_len = 5, "a.txt"
                0x00, 0x05, b'a', b'.', b't', b'x', b't',
                // body_len = 3, "xyz"
                0x00, 0x00, 0x00, 0x03, b'x', b'y', b'z',
            ],
        );
        let decoded = decode_received_record(&raw);
        assert_eq!(decoded.payload_id, 7);
        assert_eq!(decoded.offset, 2);
        assert_eq!(decoded.total_size, 5);
        assert!(decoded.last);
        assert_eq!(decoded.name, "a.txt");
        assert_eq!(decoded.body, b"xyz");
    }

    #[test]
    fn keep_alive_is_acked() {
        let (mut a, mut b) = connected_pair();
        assert_eq!(a.send_keep_alive(), 0);
        let out = a.outbound_drain().expect("keep alive");
        assert_eq!(b.feed_inbound(&out), 0);
        // The peer must answer with an ack rather than ignoring it.
        let ack = b.outbound_drain().expect("keep alive ack");
        assert_eq!(a.feed_inbound(&ack), 0);
        assert_eq!(a.state, State::Handshaking);
    }

    #[test]
    fn unaccepted_file_payload_is_ignored_and_cannot_complete_session() {
        let (mut sender, mut receiver) = connected_pair();
        // Sending a FILE payload before any INTRODUCTION or acceptance must be ignored.
        assert_eq!(sender.open_file("uninvited.txt", 4), 0);
        assert_eq!(sender.write_chunk(b"nope"), 0);
        sender.close_file();
        settle(&mut sender, &mut receiver);
        assert_eq!(receiver.state, State::Handshaking);
        assert!(drain_all_received(&mut receiver).is_empty());

        // Even after INTRODUCTION puts the receiver in AwaitingAccept, FILE chunks
        // arriving before local acceptance must not be staged or complete the session.
        let (mut sender, mut receiver) = connected_pair();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "secret.txt".to_string(),
            size_bytes: 4,
            mime_type: "text/plain".to_string(),
            payload_id: 0,
        }]);
        assert_eq!(sender.queue_introduction(), 0);
        settle(&mut sender, &mut receiver);
        assert_eq!(receiver.state, State::AwaitingAccept);

        assert_eq!(sender.open_file("secret.txt", 4), 0);
        assert_eq!(sender.write_chunk(b"evil"), 0);
        sender.close_file();
        settle(&mut sender, &mut receiver);
        assert_eq!(receiver.state, State::AwaitingAccept);
        assert!(drain_all_received(&mut receiver).is_empty());
    }

    #[test]
    fn multi_file_receive_stays_transferring_until_every_announced_file_finishes() {
        let (mut sender, mut receiver) = connected_pair();
        let first_bytes = b"first file payload".to_vec();
        let second_bytes = b"second file payload!".to_vec();
        sender.set_pending_files_for_send(vec![
            FileMeta {
                name: "first.txt".to_string(),
                size_bytes: first_bytes.len() as u64,
                mime_type: "text/plain".to_string(),
                payload_id: 0,
            },
            FileMeta {
                name: "second.txt".to_string(),
                size_bytes: second_bytes.len() as u64,
                mime_type: "text/plain".to_string(),
                payload_id: 0,
            },
        ]);
        assert_eq!(sender.queue_introduction(), 0);
        settle(&mut sender, &mut receiver);
        assert_eq!(receiver.accept(true, ""), 0);
        settle(&mut sender, &mut receiver);

        assert_eq!(sender.open_file("first.txt", first_bytes.len() as i64), 0);
        assert_eq!(sender.write_chunk(&first_bytes), 0);
        sender.close_file();
        settle(&mut sender, &mut receiver);

        let first_records = drain_all_received(&mut receiver);
        assert_eq!(first_records.len(), 1);
        assert_eq!(first_records[0].name, "first.txt");
        assert_eq!(first_records[0].body, first_bytes);
        assert!(first_records[0].last);
        assert_eq!(
            receiver.state,
            State::Transferring,
            "completing file 1 of 2 must not terminate the session before file 2 arrives",
        );

        assert_eq!(sender.open_file("second.txt", second_bytes.len() as i64), 0);
        assert_eq!(sender.write_chunk(&second_bytes), 0);
        sender.close_file();
        settle(&mut sender, &mut receiver);

        let second_records = drain_all_received(&mut receiver);
        assert_eq!(second_records.len(), 1);
        assert_eq!(second_records[0].name, "second.txt");
        assert_eq!(second_records[0].body, second_bytes);
        assert!(second_records[0].last);
        assert_eq!(receiver.state, State::Completed);
    }

    #[test]
    fn bytes_recvs_is_bounded_across_distinct_payload_ids() {
        let mut session = test_session(Role::Responder, "Bob", Vec::new());
        for id in 1..=(MAX_BYTES_RECVS as i64 + 8) {
            let pt = frame::PayloadTransferFrame {
                packet_type: frame::PayloadPacketType::Data as i32,
                payload_header: Some(frame::PayloadHeader {
                    id,
                    r#type: frame::PayloadType::Bytes as i32,
                    total_size: 100,
                    ..Default::default()
                }),
                payload_chunk: Some(frame::PayloadChunk {
                    flags: Some(0),
                    offset: Some(0),
                    body: Some(vec![0xAA; 64]),
                }),
                ..Default::default()
            };
            assert_eq!(session.handle_payload_transfer(pt), 0);
        }
        assert!(
            session.bytes_recvs.len() <= MAX_BYTES_RECVS,
            "bytes_recvs grew to {}",
            session.bytes_recvs.len(),
        );
    }

    #[test]
    fn unannounced_file_and_spoofed_name_and_second_intro_are_blocked() {
        let (mut sender, mut receiver) = connected_pair();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "photo.jpg".to_string(),
            size_bytes: 4,
            mime_type: "image/jpeg".to_string(),
            payload_id: 0,
        }]);
        assert_eq!(sender.queue_introduction(), 0);
        settle(&mut sender, &mut receiver);
        let announced_id = receiver.pending_files()[0].payload_id;
        assert_eq!(receiver.accept(true, ""), 0);
        settle(&mut sender, &mut receiver);

        // A second INTRODUCTION mid-transfer cannot overwrite pending_files.
        let second_intro = payload::build_introduction_frame(
            &[FileMeta {
                name: "evil.apk".to_string(),
                size_bytes: 4,
                mime_type: "application/vnd.android.package-archive".to_string(),
                payload_id: 0,
            }],
            9999,
        );
        assert_eq!(receiver.handle_sharing_frame(&second_intro), 0);
        assert_eq!(receiver.pending_files().len(), 1);
        assert_eq!(receiver.pending_files()[0].name, "photo.jpg");

        // An unannounced FILE payload id is ignored.
        let unannounced = frame::PayloadTransferFrame {
            packet_type: frame::PayloadPacketType::Data as i32,
            payload_header: Some(payload::payload_header(9999, frame::PayloadType::File, 4, "evil.apk")),
            payload_chunk: Some(frame::PayloadChunk {
                flags: Some(payload::FLAG_LAST),
                offset: Some(0),
                body: Some(b"evil".to_vec()),
            }),
            ..Default::default()
        };
        assert_eq!(receiver.handle_payload_transfer(unannounced), 0);
        assert!(drain_all_received(&mut receiver).is_empty());

        // A spoofed PayloadHeader.file_name for the announced id still records the accepted name.
        let spoofed = frame::PayloadTransferFrame {
            packet_type: frame::PayloadPacketType::Data as i32,
            payload_header: Some(payload::payload_header(announced_id, frame::PayloadType::File, 4, "evil.apk")),
            payload_chunk: Some(frame::PayloadChunk {
                flags: Some(payload::FLAG_LAST),
                offset: Some(0),
                body: Some(b"good".to_vec()),
            }),
            ..Default::default()
        };
        assert_eq!(receiver.handle_payload_transfer(spoofed.clone()), 0);
        let records = drain_all_received(&mut receiver);
        assert_eq!(records.len(), 1);
        assert_eq!(records[0].name, "photo.jpg");
        assert_eq!(receiver.state, State::Completed);

        // Replaying the completed chunk produces no duplicate record.
        assert_eq!(receiver.handle_payload_transfer(spoofed), 0);
        assert!(drain_all_received(&mut receiver).is_empty());
    }

    #[test]
    fn out_of_order_file_chunk_and_payload_cancel_fail_session() {
        let (mut sender, mut receiver) = connected_pair();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "doc.bin".to_string(),
            size_bytes: 10,
            mime_type: String::new(),
            payload_id: 0,
        }]);
        assert_eq!(sender.queue_introduction(), 0);
        settle(&mut sender, &mut receiver);
        let id = receiver.pending_files()[0].payload_id;
        assert_eq!(receiver.accept(true, ""), 0);

        // Non-zero first offset must fail instead of silently corrupting the file.
        let gapped = frame::PayloadTransferFrame {
            packet_type: frame::PayloadPacketType::Data as i32,
            payload_header: Some(payload::payload_header(id, frame::PayloadType::File, 10, "doc.bin")),
            payload_chunk: Some(frame::PayloadChunk {
                flags: Some(0),
                offset: Some(5),
                body: Some(b"12345".to_vec()),
            }),
            ..Default::default()
        };
        assert_eq!(receiver.handle_payload_transfer(gapped), -2);
        assert_eq!(receiver.state, State::Failed);

        // PayloadCanceled control frame fails a live session.
        let (mut _s2, mut r2) = connected_pair();
        let cancel_ctrl = frame::PayloadTransferFrame {
            packet_type: frame::PayloadPacketType::Control as i32,
            control_message: Some(frame::ControlMessage {
                event: frame::ControlEventType::PayloadCanceled as i32,
                offset: 0,
            }),
            ..Default::default()
        };
        assert_eq!(r2.handle_payload_transfer(cancel_ctrl), -2);
        assert_eq!(r2.state, State::Failed);
    }

    #[test]
    fn zero_byte_file_completes_on_close_file() {
        let (mut sender, mut receiver) = connected_pair();
        sender.set_pending_files_for_send(vec![FileMeta {
            name: "empty.txt".to_string(),
            size_bytes: 0,
            mime_type: "text/plain".to_string(),
            payload_id: 0,
        }]);
        assert_eq!(sender.queue_introduction(), 0);
        settle(&mut sender, &mut receiver);
        assert_eq!(receiver.accept(true, ""), 0);
        settle(&mut sender, &mut receiver);

        assert_eq!(sender.open_file("empty.txt", 0), 0);
        assert_eq!(sender.close_file(), 0);
        assert_eq!(sender.state, State::Completed);
        settle(&mut sender, &mut receiver);

        let records = drain_all_received(&mut receiver);
        assert_eq!(records.len(), 1);
        assert_eq!(records[0].name, "empty.txt");
        assert!(records[0].body.is_empty());
        assert!(records[0].last);
        assert_eq!(receiver.state, State::Completed);
    }
}
