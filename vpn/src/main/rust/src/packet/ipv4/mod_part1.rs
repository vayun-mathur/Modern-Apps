mod tests {
    use super::{Ipv4, Ipv4Decoder, Ipv4Header, Ipv4PayloadDecoder};
    use crate::packet::{
        DecodeError, Decoder, IpNextProtocol, PacketKind, UdpDecoder, UdpHeader,
    };
    use std::net::Ipv4Addr;

    const EXAMPLE_IPV4_ICMP: &[u8] = &[
        0x45, 0x83, 0x0, 0x54, 0xa3, 0x13, 0x40, 0x0, 0x40, 0x1, 0xc6, 0x26, 0xa, 0x8c, 0xc2, 0xdd,
        0x1, 0x2, 0x3, 0x4, 0x8, 0x0, 0x51, 0x13, 0x0, 0x2b, 0x0, 0x1, 0xb1, 0x5c, 0x87, 0x68, 0x0,
        0x0, 0x0, 0x0, 0xa8, 0x28, 0x7, 0x0, 0x0, 0x0, 0x0, 0x0, 0x10, 0x11, 0x12, 0x13, 0x14,
        0x15, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, 0x1c, 0x1d, 0x1e, 0x1f, 0x20, 0x21, 0x22, 0x23,
        0x24, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2a, 0x2b, 0x2c, 0x2d, 0x2e, 0x2f, 0x30, 0x31, 0x32,
        0x33, 0x34, 0x35, 0x36, 0x37,
    ];

    fn example_ipv4_udp_bytes() -> Vec<u8> {
        let mut h = Ipv4Header::new_for_length(
            Ipv4Addr::new(1, 2, 3, 4),
            Ipv4Addr::new(255, 254, 253, 252),
            IpNextProtocol::Udp,
            (UdpHeader::LEN + 12) as u16,
        );
        h.header_checksum = 0x78c4;
        let u = UdpHeader::new(12345, 65421, (UdpHeader::LEN + 12) as u16, 0x6b0f);
        let mut out = Vec::with_capacity(Ipv4Header::LEN + UdpHeader::LEN + 12);
        out.extend_from_slice(&h.to_bytes());
        out.extend_from_slice(&u.to_bytes());
        out.extend_from_slice(b"Hello there!");
        out
    }

    const EXAMPLE_IPV4_UDP_RAW: &[u8] = &[
        0x45, 0x0, 0x0, 0x28, 0x0, 0x0, 0x0, 0x0, 0x40, 0x11, 0x78, 0xc4, 0x1, 0x2, 0x3, 0x4, 0xff,
        0xfe, 0xfd, 0xfc, 0x30, 0x39, 0xff, 0x8d, 0x0, 0x14, 0x6b, 0x0f, 0x48, 0x65, 0x6c, 0x6c,
        0x6f, 0x20, 0x74, 0x68, 0x65, 0x72, 0x65, 0x21,
    ];

    /// Test that [`decode_ref`] can decode a valid IPv4/UDP packet.
    #[test]
    fn ipv4_decode_and_validate() {
        let ipv4 = Decoder::<[u8], Ipv4<[u8]>>::decode_ref(
            &Ipv4Decoder::CHECK_ALL,
            EXAMPLE_IPV4_UDP_RAW,
        )
        .expect("IPv4 packet is valid");
        let ipv4_udp = Ipv4PayloadDecoder::<UdpDecoder>::CHECK_ALL
            .decode_ref(ipv4)
            .expect("IPv4/UDP packet is valid");

        assert_eq!(ipv4_udp.as_bytes(), EXAMPLE_IPV4_UDP_RAW);
    }

    /// Test that [`decode_ref`] errors on a bad IPv4 checksum.
    #[test]
    fn ipv4_decode_invalid_checksum() {
        let mut raw = example_ipv4_udp_bytes();
        let mut hdr = Ipv4Header::from_bytes(&raw).unwrap();
        hdr.header_checksum = 1234;
        hdr.write_to(&mut raw).unwrap();

        let _ipv4_with_bad_checksum =
            Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::UNCHECKED, &raw[..])
                .expect("Validation is disabled");

        let Err(DecodeError::InvalidValue("checksum")) =
            Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&Ipv4Decoder::CHECK_ALL, &raw[..])
        else {
            panic!("Must fail with checksum error");
        };
    }

    /// Test that the [`Ipv4Header`] + [`UdpHeader`] serialization matches the expected wire layout.
    #[test]
    fn ipv4_layout() {
        assert_eq!(example_ipv4_udp_bytes(), EXAMPLE_IPV4_UDP_RAW);
    }

    #[test]
    fn ipv4_header_layout() {
        let packet = Ipv4::<[u8]>::try_ref_from_bytes(EXAMPLE_IPV4_ICMP).unwrap();
        let header = packet.header();

        assert_eq!(header.version(), 4);
        assert_eq!(header.ihl(), 5);
        assert_eq!(header.dscp(), 32);
        assert_eq!(header.ecn(), 0x3);
        assert_eq!(header.total_len, 84);
        assert_eq!(header.identification, 41747);
        assert!(header.dont_fragment());
        assert!(!header.more_fragments());
        assert_eq!(header.fragment_offset(), 0);
        assert_eq!(header.time_to_live, 64);
        assert_eq!(header.protocol, IpNextProtocol::Icmp);
        assert_eq!(header.header_checksum, 0xc626);
        assert_eq!(header.source(), Ipv4Addr::new(10, 140, 194, 221));
        assert_eq!(header.destination(), Ipv4Addr::new(1, 2, 3, 4));

        assert_eq!(packet.payload_bytes().len() + Ipv4Header::LEN, usize::from(header.total_len));
    }
}
