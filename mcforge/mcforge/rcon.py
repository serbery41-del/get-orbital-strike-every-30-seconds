"""Minimal Source-RCON client (stdlib only).

Implements just enough of the RCON protocol to authenticate and run
commands on a local Minecraft dedicated server::

    with RconClient(password=...) as rcon:
        print(rcon.command("say hello"))

Packets are little-endian ``<size, id, type>`` followed by a
null-terminated payload and a trailing null byte. Auth uses type 3,
command execution type 2; long responses are collected until a sentinel
empty packet (type 0) echoes back, which is the standard way to know a
multi-packet response is complete.
"""

from __future__ import annotations

import socket
import struct
from typing import Optional


class RconError(Exception):
    """Raised on connection, authentication or protocol failures."""


def _packet(pkt_id: int, pkt_type: int, payload: str) -> bytes:
    body = struct.pack("<ii", pkt_id, pkt_type) + payload.encode("utf-8") + b"\x00\x00"
    return struct.pack("<i", len(body)) + body


class RconClient:
    def __init__(self, host: str = "127.0.0.1", port: int = 25575,
                 password: str = "", timeout: float = 15.0):
        self.host = host
        self.port = port
        self.password = password
        self.timeout = timeout
        self._sock: Optional[socket.socket] = None
        self._next_id = 2

    # -- lifecycle ---------------------------------------------------------
    def connect(self) -> "RconClient":
        try:
            self._sock = socket.create_connection(
                (self.host, self.port), timeout=self.timeout)
        except OSError as exc:
            raise RconError(
                f"cannot connect to RCON at {self.host}:{self.port} ({exc}). "
                "Is enable-rcon=true in server.properties and the server running?"
            ) from exc
        self._authenticate()
        return self

    def close(self) -> None:
        if self._sock is not None:
            try:
                self._sock.close()
            finally:
                self._sock = None

    def __enter__(self) -> "RconClient":
        return self.connect()

    def __exit__(self, *exc) -> None:
        self.close()

    # -- protocol ----------------------------------------------------------
    def _read_exact(self, n: int) -> bytes:
        data = b""
        while len(data) < n:
            chunk = self._sock.recv(n - len(data))  # type: ignore[union-attr]
            if not chunk:
                raise RconError("RCON connection closed by server")
            data += chunk
        return data

    def _recv_packet(self):
        (size,) = struct.unpack("<i", self._read_exact(4))
        if size < 10 or size > 4_194_304:
            raise RconError(f"implausible RCON packet size {size}")
        data = self._read_exact(size)
        pkt_id, pkt_type = struct.unpack("<ii", data[:8])
        payload = data[8:].split(b"\x00", 1)[0].decode("utf-8", "replace")
        return pkt_id, pkt_type, payload

    def _authenticate(self) -> None:
        self._sock.sendall(_packet(1, 3, self.password))  # type: ignore[union-attr]
        pkt_id, _ptype, _payload = self._recv_packet()
        if pkt_id == -1:
            raise RconError("RCON authentication failed (wrong password?)")

    def command(self, cmd: str) -> str:
        """Run one command; return its (possibly multi-packet) response."""
        if self._sock is None:
            raise RconError("not connected")
        cmd_id = self._next_id
        sentinel_id = self._next_id + 1
        self._next_id += 2
        self._sock.sendall(_packet(cmd_id, 2, cmd))
        self._sock.sendall(_packet(sentinel_id, 0, ""))
        parts = []
        while True:
            pkt_id, _ptype, payload = self._recv_packet()
            if pkt_id == sentinel_id:
                break
            if pkt_id == cmd_id and payload:
                parts.append(payload)
        return "".join(parts)
