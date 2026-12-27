"""One-shot loopback peer for the optional Kotlin interoperability test."""

import ipaddress
import threading

from protocol import Listener

if __name__ == "__main__":
    done = threading.Event()
    peer = Listener(
        ipaddress.ip_interface("127.0.0.1/32"),
        lambda event: done.set() if event[0] == "closed" else None,
        port=0,
    )
    print(peer.sock.getsockname()[1], peer.pin, peer.fingerprint, flush=True)
    thread = threading.Thread(target=peer.loop, daemon=True)
    thread.start()
    ok = done.wait(20)
    peer.stop()
    thread.join(2)
    raise SystemExit(0 if ok else 1)
