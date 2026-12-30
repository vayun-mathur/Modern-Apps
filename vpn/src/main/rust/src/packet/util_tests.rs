//! Extended checksum / pseudo-header tests.
#![cfg(test)]
use super::util::*;
use super::*;
use std::net::{Ipv4Addr, Ipv6Addr};

#[test]
fn checksum_empty_and_known_vectors() {
    assert_eq!(checksum(&[]), 0xFFFF);
    assert_eq!(checksum(&[&[]]), 0xFFFF);
    assert_eq!(checksum(&[&[0xFF, 0xFF]]), 0);
    // Odd length: single byte 0x01 pads to 0x0100, complement 0xFEFF.
    assert_eq!(checksum(&[&[0x01]]), 0xFEFF);
    // Split slices sum like one slice.
    assert_eq!(checksum(&[&[0x12, 0x34], &[0x56]]), checksum(&[&[0x12, 0x34, 0x56]]));
}

#[test]
fn checksum_self_consistency_ipv4_header() {
    let mut h = Ipv4Header::new_for_length(
        Ipv4Addr::new(1, 2, 3, 4),
        Ipv4Addr::new(5, 6, 7, 8),
        IpNextProtocol::Tcp,
        0,
    );
    let computed = checksum(&[&h.to_bytes()]);
    h.header_checksum = computed;
    assert_eq!(checksum(&[&h.to_bytes()]), 0);
    // with_skip recomputes the checksum ignoring the stored field.
    assert_eq!(checksum_ipv4_with_skip(&h.to_bytes()), computed);
    assert_eq!(h.compute_checksum(), computed);
    h.header_checksum = 0xBEEF;
    assert_eq!(checksum_ipv4_with_skip(&h.to_bytes()), computed);
    assert_ne!(checksum(&[&h.to_bytes()]), 0);
}

#[test]
fn checksum_udp_zero_maps_to_ffff() {
    let c = checksum_udp(
        PseudoHeaderV4::from_bytes(0, 0, IpNextProtocol::Udp, &[0xFF, 0xFF]),
        &[0xFF, 0xFF],
    );
    assert_ne!(c, 0);
    let direct = checksum(&[&[0xFF, 0xFF]]);
    assert_eq!(direct, 0);
}

#[test]
fn pseudo_header_v4_fields() {
    let ph = PseudoHeaderV4::from_bytes(0x01020304, 0x05060708, IpNextProtocol::Udp, &[0u8; 20]);
    assert_eq!(ph.protocol, IpNextProtocol::Udp);
    assert_eq!(ph.length, 20);
    assert_eq!(ph.source, 0x01020304);
    assert_eq!(ph.to_bytes().len(), 12);
}

#[test]
fn pseudo_header_v6_fields() {
    let src: u128 = Ipv6Addr::LOCALHOST.into();
    let ph = PseudoHeaderV6::from_bytes(src, src, IpNextProtocol::Tcp, &[0u8; 7]);
    assert_eq!(ph.protocol, IpNextProtocol::Tcp);
    assert_eq!(ph.length, 7);
    assert_eq!(ph.to_bytes().len(), 36);
}

#[test]
fn udp_tcp_checksum_roundtrip_v4() {
    let payload = b"roundtrip!";
    let mut udp_hdr = UdpHeader::new(1111, 2222, (UdpHeader::LEN + payload.len()) as u16, 0);
    let mut udp_bytes = udp_hdr.to_bytes().to_vec();
    udp_bytes.extend_from_slice(payload);
    let udp = super::Udp::<[u8]>::try_ref_from_bytes(&udp_bytes).unwrap();
    let ph = PseudoHeaderV4::from_udp(0x0A000001, 0x0A000002, udp);
    let csum = checksum_udp_with_skip(ph, udp);
    udp_hdr.checksum = csum;
    let mut full = udp_hdr.to_bytes().to_vec();
    full.extend_from_slice(payload);
    let udp2 = super::Udp::<[u8]>::try_ref_from_bytes(&full).unwrap();
    let ph2 = PseudoHeaderV4::from_udp(0x0A000001, 0x0A000002, udp2);
    assert_eq!(checksum_udp_with_skip(ph2, udp2), csum);
}
