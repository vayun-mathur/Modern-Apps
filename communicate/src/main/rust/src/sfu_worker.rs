#![forbid(unsafe_code)]
//! Dedicated single-threaded SFU call loop handling UDP/TCP+`TurnTlsProxy` I/O, ICE STUN checks,
//! DHE-SRTP hop protection, per-frame E2EE, MRP control packets, and multi-participant audio.

use std::net::SocketAddr;
use std::sync::atomic::Ordering;
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

use crate::sfu_crypto::{
    encode_rtp_header, random_bytes_32, FrameCryptoContext, MediaSecret, RatchetCounter, RtpHeader,
    SfuSrtpHop,
};
use crate::sfu_mrp::{
    decode_device_to_device, decode_sfu_to_device, encode_device_to_device, encode_device_to_sfu,
    DeviceToDeviceBody, DeviceToDeviceMessage, DeviceToSfuMessage, MrpStream, SfuToDeviceMessage,
};
use crate::sfu_proto::{
    is_valid_demux_id, split_ssrc, ssrc_for_demux_layer, DemuxId, GroupMemberMap, JoinResponse,
    SfuClientStatus, LAYER_AUDIO, LAYER_DATA,
};
use crate::sfu_session::{
    ControlCmd, OutgoingAudio, SfuTransport, SharedState, SFU_PT_DATA, SFU_PT_OPUS, SFU_PT_PCM16,
};
use crate::sfu_stun::{
    build_ice_binding_request, build_ice_binding_success, is_stun_binding_success,
    parse_stun_binding_request_tx, random_tx_id, SfuEvent,
};

const MAX_EVENTS: usize = 128;

pub(crate) struct WorkerInit {
    pub(crate) group_id: Vec<u8>,
    pub(crate) local_ufrag: String,
    pub(crate) local_pwd: String,
    pub(crate) join: JoinResponse,
    pub(crate) hop: SfuSrtpHop,
    pub(crate) frame_crypto: FrameCryptoContext,
    pub(crate) transport: SfuTransport,
    pub(crate) shared: Arc<SharedState>,
}

pub(crate) fn run_sfu_loop(mut ctx: WorkerInit) {
    let start = Instant::now();
    let local_demux = ctx.join.demux_id;
    let audio_ssrc = ssrc_for_demux_layer(local_demux, LAYER_AUDIO);
    let data_ssrc = ssrc_for_demux_layer(local_demux, LAYER_DATA);
    let mut member_map = GroupMemberMap::new();
    let mut mrp = MrpStream::new();
    let mut audio_seq: u16 = 1;
    let mut audio_ts: u32 = 0;
    let mut data_seq: u16 = 1;
    let mut ice_connected = false;
    let mut stun_tx_id = random_tx_id();
    let mut last_stun = start.checked_sub(Duration::from_secs(10)).unwrap_or(start);
    let mut last_hb = start;
    let mut rx_packets: Vec<(Vec<u8>, SocketAddr)> = Vec::new();

    while !ctx.shared.stop.load(Ordering::Acquire) {
        let now = Instant::now();
        let pending_cmds: Vec<ControlCmd> =
            ctx.shared.cmds.lock().map(|mut q| q.drain(..).collect()).unwrap_or_default();
        let mut leaving = false;
        for cmd in pending_cmds {
            match cmd {
                ControlCmd::SetMembers(m) => member_map.set_members(&m),
                ControlCmd::AddPeerKey(d, r, s) => ctx.frame_crypto.add_receive_key(d, r, s),
                ControlCmd::MuteChanged if ice_connected => {
                    send_heartbeat(&mut ctx, data_ssrc, &mut data_seq);
                }
                ControlCmd::MuteChanged => {}
                ControlCmd::Leave => leaving = true,
            }
        }
        if leaving {
            send_leave_packets(&mut ctx, local_demux, data_ssrc, &mut data_seq);
            break;
        }

        let stun_interval =
            if ice_connected { Duration::from_secs(5) } else { Duration::from_millis(80) };
        if now.saturating_duration_since(last_stun) >= stun_interval {
            last_stun = now;
            stun_tx_id = random_tx_id();
            let req = build_ice_binding_request(
                &stun_tx_id,
                &ctx.join.server_ice_ufrag,
                &ctx.local_ufrag,
                &ctx.join.server_ice_pwd,
            );
            ctx.transport.send(&req);
        }

        rx_packets.clear();
        ctx.transport.recv_all(&mut rx_packets);
        for (pkt, from) in rx_packets.drain(..) {
            let Some(&first) = pkt.first() else { continue };
            if first <= 3 {
                if is_stun_binding_success(&pkt, &stun_tx_id) && !ice_connected {
                    ice_connected = true;
                    on_ice_connected(&mut ctx, local_demux, data_ssrc, &mut data_seq);
                    last_hb = now;
                } else if let Some(req_tx) = parse_stun_binding_request_tx(&pkt) {
                    let resp = build_ice_binding_success(&req_tx, from, &ctx.local_pwd);
                    ctx.transport.send(&resp);
                    if !ice_connected {
                        ice_connected = true;
                        on_ice_connected(&mut ctx, local_demux, data_ssrc, &mut data_seq);
                        last_hb = now;
                    }
                }
            } else if (first >> 6) == 2 {
                handle_srtp_packet(
                    &mut ctx,
                    &mut member_map,
                    &mut mrp,
                    local_demux,
                    data_ssrc,
                    &mut data_seq,
                    start,
                    now,
                    &pkt,
                );
            }
        }

        if ice_connected {
            flush_mrp_and_audio(
                &mut ctx,
                &mut mrp,
                audio_ssrc,
                data_ssrc,
                &mut audio_seq,
                &mut audio_ts,
                &mut data_seq,
                &mut last_hb,
                now,
            );
        }
        thread::sleep(Duration::from_millis(5));
    }
}

#[allow(clippy::too_many_arguments)]
fn handle_srtp_packet(
    ctx: &mut WorkerInit,
    member_map: &mut GroupMemberMap,
    mrp: &mut MrpStream,
    local_demux: DemuxId,
    data_ssrc: u32,
    data_seq: &mut u16,
    start: Instant,
    now: Instant,
    pkt: &[u8],
) {
    let Ok((hdr, payload)) = ctx.hop.rx.unprotect_rtp(pkt) else { return };
    let (sender_demux, layer) = split_ssrc(hdr.ssrc);
    if layer == LAYER_DATA || hdr.payload_type == SFU_PT_DATA {
        handle_data_packet(
            ctx,
            member_map,
            mrp,
            sender_demux,
            local_demux,
            data_ssrc,
            data_seq,
            &payload,
        );
    } else if layer == LAYER_AUDIO && sender_demux != local_demux {
        if let Ok(plain) = ctx.frame_crypto.decrypt_frame(sender_demux, &payload) {
            let is_pcm16 = hdr.payload_type == SFU_PT_PCM16;
            let arr_ms = now.saturating_duration_since(start).as_millis() as i64;
            if let Ok(mut router) = ctx.shared.audio_router.lock() {
                router.push_frame(sender_demux, hdr.sequence_number, arr_ms, is_pcm16, plain, now);
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn flush_mrp_and_audio(
    ctx: &mut WorkerInit,
    mrp: &mut MrpStream,
    audio_ssrc: u32,
    data_ssrc: u32,
    audio_seq: &mut u16,
    audio_ts: &mut u32,
    data_seq: &mut u16,
    last_hb: &mut Instant,
    now: Instant,
) {
    for (mrp_hdr, body) in mrp.poll_transmits(now) {
        let wire = encode_device_to_sfu(&DeviceToSfuMessage {
            leave: false,
            mrp_header: Some(mrp_hdr),
            content: if body.is_empty() { None } else { Some(body) },
        });
        send_data_rtp(&mut ctx.hop, &mut ctx.transport, data_ssrc, data_seq, &wire);
    }
    if let Some(ack_hdr) = mrp.take_ack() {
        let wire = encode_device_to_sfu(&DeviceToSfuMessage {
            leave: false,
            mrp_header: Some(ack_hdr),
            content: None,
        });
        send_data_rtp(&mut ctx.hop, &mut ctx.transport, data_ssrc, data_seq, &wire);
    }
    if now.saturating_duration_since(*last_hb) >= Duration::from_secs(2) {
        *last_hb = now;
        send_heartbeat(ctx, data_ssrc, data_seq);
    }
    if !ctx.shared.muted.load(Ordering::Acquire) {
        let frames: Vec<OutgoingAudio> =
            ctx.shared.outgoing_audio.lock().map(|mut q| q.drain(..).collect()).unwrap_or_default();
        for frame in frames {
            if let Ok(e2ee) = ctx.frame_crypto.encrypt_frame(&frame.data) {
                let pt = if frame.is_pcm16 { SFU_PT_PCM16 } else { SFU_PT_OPUS };
                let rtp_hdr = encode_rtp_header(&RtpHeader {
                    marker: false,
                    payload_type: pt,
                    sequence_number: *audio_seq,
                    timestamp: *audio_ts,
                    ssrc: audio_ssrc,
                    header_len: 12,
                });
                *audio_seq = audio_seq.wrapping_add(1);
                *audio_ts = audio_ts.wrapping_add(960);
                if let Ok(srtp) = ctx.hop.tx.protect_rtp(&rtp_hdr, &e2ee) {
                    ctx.transport.send(&srtp);
                }
            }
        }
    } else if let Ok(mut q) = ctx.shared.outgoing_audio.lock() {
        q.clear();
    }
}

fn send_leave_packets(
    ctx: &mut WorkerInit,
    local_demux: DemuxId,
    data_ssrc: u32,
    data_seq: &mut u16,
) {
    let leave_sfu = encode_device_to_sfu(&DeviceToSfuMessage { leave: true, ..Default::default() });
    send_data_rtp(&mut ctx.hop, &mut ctx.transport, data_ssrc, data_seq, &leave_sfu);
    let leaving_d2d = encode_device_to_device(&DeviceToDeviceMessage {
        group_id: ctx.group_id.clone(),
        body: DeviceToDeviceBody::Leaving { demux_id: local_demux },
    });
    send_data_rtp(&mut ctx.hop, &mut ctx.transport, data_ssrc, data_seq, &leaving_d2d);
    ctx.shared.joined.store(false, Ordering::Release);
    push_event(&ctx.shared, SfuEvent::Left { reason: "LOCAL_LEAVE".to_owned() });
}

fn on_ice_connected(
    ctx: &mut WorkerInit,
    local_demux: DemuxId,
    data_ssrc: u32,
    data_seq: &mut u16,
) {
    if ctx.join.client_status == SfuClientStatus::Active {
        ctx.shared.joined.store(true, Ordering::Release);
        push_event(
            &ctx.shared,
            SfuEvent::Joined { demux_id: local_demux, era_id: ctx.join.era_id.clone() },
        );
    }
    send_local_media_key(ctx, local_demux, data_ssrc, data_seq);
    send_heartbeat(ctx, data_ssrc, data_seq);
}

#[allow(clippy::too_many_arguments)]
fn handle_data_packet(
    ctx: &mut WorkerInit,
    member_map: &mut GroupMemberMap,
    mrp: &mut MrpStream,
    sender_demux: DemuxId,
    local_demux: DemuxId,
    data_ssrc: u32,
    data_seq: &mut u16,
    payload: &[u8],
) {
    if sender_demux == 0 {
        let Ok(msg) = decode_sfu_to_device(payload) else { return };
        if let Some(hdr) = &msg.mrp_header {
            let body = msg.content.clone().unwrap_or_default();
            if let Ok(reassembled) = mrp.receive(hdr, body) {
                for inner in reassembled {
                    if !inner.is_empty() {
                        if let Ok(inner_msg) = decode_sfu_to_device(&inner) {
                            apply_sfu_msg(
                                ctx,
                                member_map,
                                local_demux,
                                data_ssrc,
                                data_seq,
                                &inner_msg,
                            );
                        }
                    }
                }
            }
        }
        apply_sfu_msg(ctx, member_map, local_demux, data_ssrc, data_seq, &msg);
        return;
    }
    let Ok(d2d) = decode_device_to_device(payload) else { return };
    match d2d.body {
        DeviceToDeviceBody::MediaKey { ratchet_counter, secret, demux_id } => {
            let who = if is_valid_demux_id(demux_id) { demux_id } else { sender_demux };
            ctx.frame_crypto.add_receive_key(who, ratchet_counter, secret);
            push_event(&ctx.shared, SfuEvent::PeerMediaKey { demux_id: who, ratchet_counter });
        }
        DeviceToDeviceBody::Heartbeat { audio_muted, video_muted, .. } => {
            member_map.update_mute(sender_demux, audio_muted, video_muted);
        }
        DeviceToDeviceBody::Leaving { demux_id } => {
            let who = if is_valid_demux_id(demux_id) { demux_id } else { sender_demux };
            if member_map.remove_participant(who).is_some() {
                ctx.frame_crypto.remove_participant(who);
                if let Ok(mut router) = ctx.shared.audio_router.lock() {
                    router.remove_participant(who);
                }
                let next = ctx.frame_crypto.reset_send_ratchet(random_bytes_32());
                update_key_snapshot(&ctx.shared, next);
                send_local_media_key(ctx, local_demux, data_ssrc, data_seq);
                push_event(
                    &ctx.shared,
                    SfuEvent::ParticipantsChanged { count: member_map.participant_count() as u32 },
                );
            }
        }
    }
}

fn apply_sfu_msg(
    ctx: &mut WorkerInit,
    member_map: &mut GroupMemberMap,
    local_demux: DemuxId,
    data_ssrc: u32,
    data_seq: &mut u16,
    msg: &SfuToDeviceMessage,
) {
    if let Some(spk) = msg.speaker_demux_id {
        push_event(&ctx.shared, SfuEvent::SpeakerChanged { demux_id: spk });
    }
    if msg.removed {
        ctx.shared.joined.store(false, Ordering::Release);
        ctx.shared.stop.store(true, Ordering::Release);
        push_event(&ctx.shared, SfuEvent::Left { reason: "REMOVED_BY_SFU".to_owned() });
        return;
    }
    if let Some(devices) = &msg.joined_or_left_devices {
        let prev_ids = member_map.participant_demux_ids();
        let next_remote: Vec<_> = devices
            .iter()
            .filter(|d| is_valid_demux_id(d.demux_id) && d.demux_id != local_demux)
            .collect();
        let mut someone_left = false;
        for old_id in &prev_ids {
            if !next_remote.iter().any(|d| d.demux_id == *old_id) {
                let _ = member_map.remove_participant(*old_id);
                ctx.frame_crypto.remove_participant(*old_id);
                if let Ok(mut router) = ctx.shared.audio_router.lock() {
                    router.remove_participant(*old_id);
                }
                someone_left = true;
            }
        }
        let mut someone_joined = false;
        for d in next_remote {
            if member_map.participant(d.demux_id).is_none() {
                someone_joined = true;
            }
            member_map.upsert_participant(d.demux_id, d.opaque_user_id.clone());
        }
        if someone_left {
            let next = ctx.frame_crypto.reset_send_ratchet(random_bytes_32());
            update_key_snapshot(&ctx.shared, next);
            send_local_media_key(ctx, local_demux, data_ssrc, data_seq);
        } else if someone_joined {
            let next = ctx.frame_crypto.advance_send_ratchet();
            update_key_snapshot(&ctx.shared, next);
            send_local_media_key(ctx, local_demux, data_ssrc, data_seq);
        }
        push_event(
            &ctx.shared,
            SfuEvent::ParticipantsChanged { count: member_map.participant_count() as u32 },
        );
    } else if let Some(ids) = &msg.current_demux_ids {
        for &id in ids {
            if is_valid_demux_id(id) && id != local_demux {
                member_map.upsert_participant(id, None);
            }
        }
        push_event(
            &ctx.shared,
            SfuEvent::ParticipantsChanged { count: member_map.participant_count() as u32 },
        );
    }
}

fn send_local_media_key(
    ctx: &mut WorkerInit,
    local_demux: DemuxId,
    data_ssrc: u32,
    data_seq: &mut u16,
) {
    let (ratchet_counter, secret) = ctx.frame_crypto.send_state();
    let msg = encode_device_to_device(&DeviceToDeviceMessage {
        group_id: ctx.group_id.clone(),
        body: DeviceToDeviceBody::MediaKey { ratchet_counter, secret, demux_id: local_demux },
    });
    send_data_rtp(&mut ctx.hop, &mut ctx.transport, data_ssrc, data_seq, &msg);
}

fn send_heartbeat(ctx: &mut WorkerInit, data_ssrc: u32, data_seq: &mut u16) {
    let msg = encode_device_to_device(&DeviceToDeviceMessage {
        group_id: ctx.group_id.clone(),
        body: DeviceToDeviceBody::Heartbeat {
            audio_muted: ctx.shared.muted.load(Ordering::Acquire),
            video_muted: true,
            sharing_screen: false,
        },
    });
    send_data_rtp(&mut ctx.hop, &mut ctx.transport, data_ssrc, data_seq, &msg);
}

fn send_data_rtp(
    hop: &mut SfuSrtpHop,
    transport: &mut SfuTransport,
    data_ssrc: u32,
    seq: &mut u16,
    payload: &[u8],
) {
    let hdr = encode_rtp_header(&RtpHeader {
        marker: true,
        payload_type: SFU_PT_DATA,
        sequence_number: *seq,
        timestamp: 0,
        ssrc: data_ssrc,
        header_len: 12,
    });
    *seq = seq.wrapping_add(1);
    if let Ok(srtp) = hop.tx.protect_rtp(&hdr, payload) {
        transport.send(&srtp);
    }
}

fn update_key_snapshot(shared: &SharedState, key: (RatchetCounter, MediaSecret)) {
    if let Ok(mut g) = shared.media_key_snapshot.lock() {
        *g = key;
    }
}

pub(crate) fn push_event(shared: &SharedState, ev: SfuEvent) {
    if let Ok(mut q) = shared.events.lock() {
        while q.len() >= MAX_EVENTS {
            let _ = q.pop_front();
        }
        q.push_back(ev);
    }
}
