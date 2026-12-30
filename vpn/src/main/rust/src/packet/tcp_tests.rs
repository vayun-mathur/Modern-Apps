mod tests {
    use crate::packet::{
        Decoder, Ipv4, Ipv4Decoder, Ipv4PayloadDecoder, Ipv6Decoder, Ipv6PayloadDecoder,
        PacketKind, Tcp, TcpDecoder,
    };

    const EXAMPLE_IPV4_TCP: &[u8] = &[
        0x45, 0x0, 0x1, 0x88, 0x47, 0x7a, 0x40, 0x0, 0x40, 0x6, 0xa5, 0x8f, 0xc0, 0xa8, 0x65, 0x7e,
        0xc0, 0xa8, 0x65, 0x97, 0xc5, 0xd8, 0x17, 0x66, 0x8f, 0x1, 0xa5, 0x50, 0xc2, 0x1d, 0x36,
        0x16, 0x80, 0x18, 0x60, 0x76, 0x7b, 0x9a, 0x0, 0x0, 0x1, 0x1, 0x8, 0xa, 0xcf, 0xc9, 0x84,
        0xe5, 0xd7, 0xd0, 0xdf, 0x50, /* payload snipped */
    ];

    #[test]
    fn tcp_header_layout() {
        let packet = Ipv4::<Tcp>::try_ref_from_bytes(EXAMPLE_IPV4_TCP).unwrap();
        let tcp = packet.payload();
        let header = tcp.header();

        assert!(header.psh());
        assert!(header.ack());

        assert!(!header.fin());
        assert!(!header.syn());
        assert!(!header.rst());
        assert!(!header.urg());
        assert!(!header.ece());
        assert!(!header.cwr());

        assert_eq!(header.data_offset(), 8);
        assert_eq!(tcp.payload(), Some(&[][..]));

        assert_eq!(header.ack_num, 3256694294);
        assert_eq!(header.seq_num, 2399249744);
        assert_eq!(header.urgent_pointer, 0);
    }

    const EXAMPLE_IPV4_TCP_SYN: &[u8] = &[
        0x45, 0x00, 0x00, 0x28, // ver+IHL, DSCP/ECN, total length = 40
        0x12, 0x34, 0x40, 0x00, // identification, flags=DF, frag offset=0
        0x40, 0x06, 0xa5, 0x48, // TTL=64, proto=TCP, header checksum
        0xc0, 0xa8, 0x01, 0x01, // src = 192.168.1.1
        0xc0, 0xa8, 0x01, 0x02, // dst = 192.168.1.2
        0x30, 0x39, 0x00, 0x50, // src port = 12345, dst port = 80
        0x00, 0x00, 0x00, 0x01, // seq = 1
        0x00, 0x00, 0x00, 0x00, // ack = 0
        0x50, 0x02, 0xff, 0xff, // data_offset=5, flags=SYN, window=65535
        0xfc, 0x04, 0x00, 0x00, // checksum=0xfc04, urgent=0
    ];

    #[test]
    fn tcp_checksum_v4() {
        let ipv4 = Ipv4Decoder::CHECK_ALL;
        let ipv4_tcp = Ipv4PayloadDecoder::<TcpDecoder>::CHECK_ALL;
        let packet = Decoder::<[u8], Ipv4<[u8]>>::decode_ref(&ipv4, EXAMPLE_IPV4_TCP_SYN).unwrap();
        let packet = ipv4_tcp.decode_ref(packet).unwrap();
        assert_eq!(packet.calculate_tcp_checksum(), 0xfc04);
    }

    const EXAMPLE_IPV6_TCP_SYN: &[u8] = &[
        0x60, 0x05, 0x9a, 0xbc, // version, flow label
        0x00, 0x28, // payload length
        0x06, // Next header: TCP
        0x40, // hop limit
        // source addr:
        0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1,
        // destination addr:
        0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1,
        // TCP:
        0x92, 0x94, 0x10, 0x92, // source port, destination port
        0x88, 0x49, 0x50, 0xeb, // seqnum
        0x00, 0x00, 0x00, 0x00, // acknum
        0xa0, 0x02, 0xff, 0xc4, // flags (SYN), window
        0xea, 0x98, 0x00, 0x00, // checksum, urgent pointer
        // tcp options:
        0x2, 0x4, 0xff, 0xc4, 0x4, 0x2, 0x8, 0xa, 0x96, 0x3, 0x51, 0x2e, 0x0, 0x0, 0x0, 0x0, 0x1,
        0x3, 0x3, 0xa,
    ];

    #[test]
    fn tcp_checksum_v6() {
        let ipv6 = Ipv6Decoder::CHECK_ALL;
        let ipv6_tcp = Ipv6PayloadDecoder::<TcpDecoder>::CHECK_ALL;
        let packet = Decoder::<[u8], crate::packet::Ipv6<[u8]>>::decode_ref(
            &ipv6,
            EXAMPLE_IPV6_TCP_SYN,
        )
        .unwrap();
        let packet = ipv6_tcp.decode_ref(packet).unwrap();
        assert_eq!(packet.calculate_tcp_checksum(), 0xea98);
    }
}
