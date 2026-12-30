//! Extra decoder-branch tests for IPv4/IPv6/TCP beyond the happy paths in-module.
#![cfg(test)]
use super::*;
use std::net::{Ipv4Addr, Ipv6Addr};

fn v4_udp_bytes(proto: IpNextProtocol, payload: &[u8]) -> Vec<u8> {
    let mut h = Ipv4Header::new_for_length(
        Ipv4Addr::new(192, 168, 0, 1),
        Ipv4Addr::new(192, 168, 0, 2),
        proto,
        payload.len() as u16,
    );
    h.header_checksum = h.compute_checksum();
    let mut v = h.to_bytes().to_vec();
    v.extend_from_slice(payload);
    v
}

fn udp_seg(payload: &[u8]) -> Vec<u8> {
    let h = UdpHeader::new(1000, 2000, (UdpHeader::LEN + payload.len()) as u16, 0);
    let mut v = h.to_bytes().to_vec();
    v.extend_from_slice(payload);
    v
}

fn fix_v4_csum(buf: &mut [u8]) {
    let mut h = Ipv4Header::from_bytes(buf).unwrap();
    h.header_checksum = 0;
    h.header_checksum = h.compute_checksum();
    h.write_to(buf).unwrap();
}

#[test]
fn ipv4_decoder_rejects_bad_version() {
    let mut b = v4_udp_bytes(IpNextProtocol::Udp, &udp_seg(b"x"));
    b[0] = 0x65; // version 6, ihl 5
    fix_v4_csum(&mut b);
    assert!(matches!(
        Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &b[..]),
        Err(DecodeError::InvalidValue("version"))
    ));
}

#[test]
fn ipv4_decoder_rejects_bad_total_len() {
    let mut b = v4_udp_bytes(IpNextProtocol::Udp, &udp_seg(b"x"));
    b.truncate(10);
    assert!(Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &b[..]).is_err());
    let mut b2 = v4_udp_bytes(IpNextProtocol::Udp, &udp_seg(b"x"));
    b2[2..4].copy_from_slice(&10u16.to_be_bytes());
    fix_v4_csum(&mut b2);
    assert!(matches!(
        Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &b2[..]),
        Err(DecodeError::InvalidValue("total_len"))
    ));
}

#[test]
fn ipv4_decoder_rejects_non5_ihl_for_no_options() {
    let mut b = v4_udp_bytes(IpNextProtocol::Udp, &udp_seg(b"x"));
    b[0] = 0x46; // ihl 6
    fix_v4_csum(&mut b);
    assert!(matches!(
        Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &b[..]),
        Err(DecodeError::InvalidValue("IHL"))
    ));
}

#[test]
fn ipv4_payload_decoder_rejects_wrong_protocol_and_fragment() {
    let b = v4_udp_bytes(IpNextProtocol::Tcp, &udp_seg(b"x"));
    let ip = Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &b[..]).unwrap();
    assert!(matches!(
        Decoder::<Ipv4<[u8]>, Ipv4<Udp>>::decode_ref(
            &Ipv4PayloadDecoder::<UdpDecoder>::CHECK_ALL,
            ip
        ),
        Err(DecodeError::InvalidValue("protocol"))
    ));
    let mut b2 = v4_udp_bytes(IpNextProtocol::Udp, &udp_seg(b"x"));
    b2[6] |= 0x20;
    fix_v4_csum(&mut b2);
    let ip2 = Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &b2[..]).unwrap();
    assert!(matches!(
        Decoder::<Ipv4<[u8]>, Ipv4<Udp>>::decode_ref(
            &Ipv4PayloadDecoder::<UdpDecoder>::CHECK_ALL,
            ip2
        ),
        Err(DecodeError::InvalidValue("fragment_offset / more_fragments"))
    ));
}

#[test]
fn ipv4_try_update_ip_len() {
    let mut b = v4_udp_bytes(IpNextProtocol::Udp, &udp_seg(b"abc"));
    let expected_len = b.len();
    let mut ip = Ipv4::<[u8]>::try_mut_from_bytes(&mut b).unwrap();
    ip.try_update_ip_len().unwrap();
    assert_eq!(usize::from(ip.header().total_len), expected_len);
}

#[test]
fn ipv6_decoder_rejects_bad_version_and_short() {
    let mut h = Ipv6Header {
        version_traffic_flow: Ipv6VersionTrafficFlow::new().with_version(4),
        payload_length: 0,
        next_header: IpNextProtocol::Tcp,
        hop_limit: 1,
        source_address: u128::from(Ipv6Addr::LOCALHOST),
        destination_address: u128::from(Ipv6Addr::LOCALHOST),
    };
    h.set_version(4);
    let b = h.to_bytes().to_vec();
    assert!(matches!(
        Decoder::<[u8], Ipv6<[u8]>>::decode_ref(&Ipv6Decoder::CHECK_ALL, &b[..]),
        Err(DecodeError::InvalidValue("version"))
    ));
    assert!(Decoder::<[u8], Ipv6<[u8]>>::decode_ref(&Ipv6Decoder::UNCHECKED, &b[..]).is_ok());
    h.set_version(6);
    h.payload_length = 100;
    let b = h.to_bytes().to_vec();
    assert!(matches!(
        Decoder::<[u8], Ipv6<[u8]>>::decode_ref(&Ipv6Decoder::CHECK_ALL, &b[..]),
        Err(DecodeError::InvalidValue("total length"))
    ));
}

#[test]
fn ipv6_header_accessors_and_total_length() {
    let mut h = Ipv6Header {
        version_traffic_flow: Ipv6VersionTrafficFlow::new().with_version(6),
        payload_length: 5,
        next_header: IpNextProtocol::Udp,
        hop_limit: 33,
        source_address: u128::from(Ipv6Addr::LOCALHOST),
        destination_address: u128::from(Ipv6Addr::LOCALHOST),
    };
    h.set_traffic_class(0xAB);
    h.set_flow_label(0x12345);
    assert_eq!(h.version(), 6);
    assert_eq!(h.traffic_class(), 0xAB);
    assert_eq!(h.flow_label(), 0x12345);
    assert_eq!(h.total_length(), Ipv6Header::LEN + 5);
    assert_eq!(h.next_protocol(), IpNextProtocol::Udp);
    assert_eq!(h.source(), Ipv6Addr::LOCALHOST);
}

#[test]
fn tcp_options_payload_slicing() {
    let mut b = vec![0u8; 20];
    b[12] = 0x60;
    b.extend_from_slice(&[1, 1, 1, 1]);
    b.extend_from_slice(b"data");
    let tcp = Tcp::<[u8]>::try_ref_from_bytes(&b).unwrap();
    assert_eq!(tcp.options_len(), Some(4));
    assert_eq!(tcp.options(), Some(&[1, 1, 1, 1][..]));
    assert_eq!(tcp.payload(), Some(&b"data"[..]));
    b[12] = 0x50;
    let tcp = Tcp::<[u8]>::try_ref_from_bytes(&b).unwrap();
    assert_eq!(tcp.options(), Some(&[][..]));
    assert_eq!(tcp.payload(), Some(&[1, 1, 1, 1, b'd', b'a', b't', b'a'][..]));
    b[12] = 0x40;
    let tcp = Tcp::<[u8]>::try_ref_from_bytes(&b).unwrap();
    assert_eq!(tcp.options_len(), None);
    assert_eq!(tcp.payload(), None);
    assert!(matches!(
        Decoder::<[u8], Tcp>::decode_ref(&TcpDecoder::CHECK_ALL, &b[..]),
        Err(DecodeError::InvalidValue("TCP data_offset"))
    ));
    assert!(TcpDecoder::UNCHECKED.decode_ref(&b[..]).is_ok());
}

#[test]
fn tcp_flags_setters_roundtrip() {
    let mut b = vec![0u8; 20];
    b[12] = 0x50;
    let mut hdr = TcpHeader::from_bytes(&b).unwrap();
    hdr.set_syn(true);
    hdr.set_ack(true);
    assert!(hdr.syn() && hdr.ack() && !hdr.fin() && !hdr.rst());
    hdr.set_fin(true);
    assert!(hdr.fin());
    assert_eq!(hdr.data_offset(), 5);
    assert_eq!(TcpDataOffset::no_options().data_offset(), 5);
}
