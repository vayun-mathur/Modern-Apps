#!/usr/bin/env python3
"""Mock MA Wi-Fi Matter Hub speaking :home:protocol v2 over framed TCP.

Use this to test the :home phone and TV client apps on your LAN before
flashing an FRDM-RW612 or custom IRIS-W106-10B board.
"""

import argparse
import json
import socket
import struct
import threading

PROTOCOL_VERSION = 2
DEFAULT_PORT = 55400

CAPABILITIES = [
    "onoff",
    "level",
    "color",
    "sensors",
    "door_lock",
    "ble_commission",
    "wifi_commission",
    "thread_br",
    "registry_edit",
    "subscriptions",
]


class MockHubState:
    def __init__(self, hub_id: str, hub_name: str):
        self.lock = threading.Lock()
        self.hub_id = hub_id
        self.hub_name = hub_name
        self.next_node_id = 1004
        self.rooms = [
            {"id": "living-room", "name": "Living room"},
            {"id": "entry", "name": "Entryway"},
        ]
        self.devices = [
            {
                "nodeId": 1001,
                "name": "Floor Lamp",
                "roomId": "living-room",
                "endpoints": [{"endpointId": 1, "clusterIds": [0x0006, 0x0008, 0x0300]}],
                "reachable": True,
                "backend": "MATTER_NODE",
                "commissioningState": "OPERATIONAL",
                "vendorId": 0xFFF1,
                "productId": 0x8001,
                "deviceType": 0x010C,
            },
            {
                "nodeId": 1002,
                "name": "Climate Sensor",
                "roomId": "living-room",
                "endpoints": [{"endpointId": 1, "clusterIds": [0x0402, 0x0405, 0x0406]}],
                "reachable": True,
                "backend": "MATTER_NODE",
                "commissioningState": "OPERATIONAL",
                "vendorId": 0xFFF1,
                "productId": 0x8002,
                "deviceType": 0x0302,
            },
            {
                "nodeId": 1003,
                "name": "Front Door Lock",
                "roomId": "entry",
                "endpoints": [{"endpointId": 1, "clusterIds": [0x0101]}],
                "reachable": True,
                "backend": "MATTER_NODE",
                "commissioningState": "OPERATIONAL",
                "vendorId": 0xFFF1,
                "productId": 0x8003,
                "deviceType": 0x000A,
            },
        ]
        self.attributes = [
            {"nodeId": 1001, "endpointId": 1, "clusterId": 0x0006, "attributeId": 0, "value": "true"},
            {"nodeId": 1001, "endpointId": 1, "clusterId": 0x0008, "attributeId": 0, "value": "180"},
            {"nodeId": 1001, "endpointId": 1, "clusterId": 0x0300, "attributeId": 7, "value": "320"},
            {"nodeId": 1002, "endpointId": 1, "clusterId": 0x0402, "attributeId": 0, "value": "2150"},
            {"nodeId": 1002, "endpointId": 1, "clusterId": 0x0405, "attributeId": 0, "value": "4820"},
            {"nodeId": 1002, "endpointId": 1, "clusterId": 0x0406, "attributeId": 0, "value": "true"},
            {"nodeId": 1003, "endpointId": 1, "clusterId": 0x0101, "attributeId": 0, "value": "1"},
        ]
        self.clients: list[socket.socket] = []

    def snapshot_msg(self) -> dict:
        return {
            "type": "snapshot",
            "snapshot": {
                "hubId": self.hub_id,
                "hubName": self.hub_name,
                "rooms": self.rooms,
                "devices": self.devices,
                "attributes": self.attributes,
                "hubInfo": {
                    "firmwareVersion": "0.1.0-mock",
                    "wifiSsid": "MockWiFi",
                    "threadActive": True,
                    "threadChannel": 15,
                    "threadNetworkName": "MA-Thread",
                },
            },
        }

    def set_attr(self, node_id: int, ep: int, cluster: int, attr_id: int, value: str) -> dict:
        attr = {
            "nodeId": node_id,
            "endpointId": ep,
            "clusterId": cluster,
            "attributeId": attr_id,
            "value": value,
        }
        self.attributes = [
            a
            for a in self.attributes
            if not (
                a["nodeId"] == node_id
                and a["endpointId"] == ep
                and a["clusterId"] == cluster
                and a["attributeId"] == attr_id
            )
        ] + [attr]
        return attr


def send_frame(sock: socket.socket, obj: dict) -> None:
    body = json.dumps(obj, separators=(",", ":")).encode("utf-8")
    sock.sendall(struct.pack(">I", len(body)) + body)


def recv_exact(sock: socket.socket, n: int) -> bytes | None:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            return None
        buf.extend(chunk)
    return bytes(buf)


def broadcast(state: MockHubState, obj: dict) -> None:
    dead = []
    for c in list(state.clients):
        try:
            send_frame(c, obj)
        except OSError:
            dead.append(c)
    for c in dead:
        if c in state.clients:
            state.clients.remove(c)


def handle_client(sock: socket.socket, state: MockHubState) -> None:
    with state.lock:
        state.clients.append(sock)
    try:
        while True:
            hdr = recv_exact(sock, 4)
            if not hdr:
                break
            (length,) = struct.unpack(">I", hdr)
            if length == 0 or length > (1 << 20):
                break
            raw = recv_exact(sock, length)
            if not raw:
                break
            msg = json.loads(raw.decode("utf-8"))
            mtype = msg.get("type")

            with state.lock:
                if mtype == "hello":
                    if msg.get("protocolVersion") != PROTOCOL_VERSION:
                        send_frame(sock, {"type": "refused", "reason": "Protocol version mismatch."})
                        break
                    send_frame(
                        sock,
                        {
                            "type": "hello_ack",
                            "protocolVersion": PROTOCOL_VERSION,
                            "hubId": state.hub_id,
                            "hubName": state.hub_name,
                            "capabilities": CAPABILITIES,
                        },
                    )
                    send_frame(sock, state.snapshot_msg())
                elif mtype == "request_snapshot":
                    send_frame(sock, state.snapshot_msg())
                elif mtype == "ping":
                    send_frame(sock, {"type": "pong", "nonce": msg.get("nonce", 0)})
                elif mtype == "invoke_command":
                    req_id = msg["requestId"]
                    nid, ep, cid, cmd = msg["nodeId"], msg["endpointId"], msg["clusterId"], msg["commandId"]
                    args = msg.get("args", {})
                    updated = None
                    if cid == 0x0006:
                        updated = state.set_attr(nid, ep, cid, 0, "true" if cmd == 1 else "false")
                    elif cid == 0x0008 and cmd == 4:
                        updated = state.set_attr(nid, ep, cid, 0, str(args.get("level", "0")))
                    elif cid == 0x0300 and cmd == 10:
                        updated = state.set_attr(nid, ep, cid, 7, str(args.get("mireds", "320")))
                    elif cid == 0x0101:
                        updated = state.set_attr(nid, ep, cid, 0, "1" if cmd == 0 else "2")
                    send_frame(sock, {"type": "command_result", "requestId": req_id, "success": updated is not None})
                    if updated is not None:
                        broadcast(state, {"type": "state_changed", "attribute": updated})
                elif mtype == "commission_by_payload":
                    req_id = msg["requestId"]
                    nid = state.next_node_id
                    state.next_node_id += 1
                    state.devices.append(
                        {
                            "nodeId": nid,
                            "name": msg.get("name") or f"Matter Light {nid}",
                            "roomId": msg.get("roomId"),
                            "endpoints": [{"endpointId": 1, "clusterIds": [0x0006, 0x0008]}],
                            "reachable": True,
                            "backend": "MATTER_NODE",
                            "commissioningState": "OPERATIONAL",
                            "deviceType": 0x0101,
                        }
                    )
                    state.set_attr(nid, 1, 0x0006, 0, "true")
                    state.set_attr(nid, 1, 0x0008, 0, "200")
                    send_frame(sock, {"type": "commission_result", "requestId": req_id, "success": True, "nodeId": nid})
                    broadcast(state, state.snapshot_msg())
                elif mtype == "rename_device":
                    for d in state.devices:
                        if d["nodeId"] == msg["nodeId"]:
                            d["name"] = msg["name"]
                    send_frame(sock, {"type": "command_result", "requestId": msg["requestId"], "success": True})
                    broadcast(state, state.snapshot_msg())
                elif mtype == "remove_device":
                    nid = msg["nodeId"]
                    state.devices = [d for d in state.devices if d["nodeId"] != nid]
                    state.attributes = [a for a in state.attributes if a["nodeId"] != nid]
                    send_frame(sock, {"type": "command_result", "requestId": msg["requestId"], "success": True})
                    broadcast(state, state.snapshot_msg())
                elif mtype == "open_commissioning_window":
                    send_frame(
                        sock,
                        {
                            "type": "commissioning_window_result",
                            "requestId": msg["requestId"],
                            "success": True,
                            "manualCode": "34970112332",
                            "qrCode": "MT:Y.K9042C00KA0648G00",
                        },
                    )
                elif mtype == "bye":
                    break
    finally:
        with state.lock:
            if sock in state.clients:
                state.clients.remove(sock)
        sock.close()


def main() -> None:
    parser = argparse.ArgumentParser(description="Mock MA Wi-Fi Matter Hub")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--hub-id", default="hub-mock-01")
    parser.add_argument("--name", default="Matter Hub (Mock)")
    args = parser.parse_args()

    state = MockHubState(args.hub_id, args.name)
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", args.port))
    srv.listen(8)
    print(f"Mock MA Matter Hub listening on 0.0.0.0:{args.port} (id={args.hub_id}, pv={PROTOCOL_VERSION})")
    print(f"Advertise via avahi: avahi-publish -s '{args.name} (MA Home)' _ma-home._tcp {args.port} fn='{args.name}' pv={PROTOCOL_VERSION} id={args.hub_id} ht=hw")
    while True:
        client, peer = srv.accept()
        print(f"Client connected from {peer}")
        threading.Thread(target=handle_client, args=(client, state), daemon=True).start()


if __name__ == "__main__":
    main()
