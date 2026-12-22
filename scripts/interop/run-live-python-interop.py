#!/usr/bin/env python3
"""
Live TCP interoperability test harness running Relais (:reticulum-core & :relais-lxst) against
unmodified upstream Python rns==1.6.2, lxmf==1.3.2, and lxst==0.6.2:
  - R1: 2 Relais peers behind real rnsd 1.6.2 (2 hops, LRPROOF nextHop, 150 KB file, PATH_RESPONSE)
  - R2: Bidirectional LXMF 1.3.2 (Opportunistic + 64 KB Resource + 0x5201..0x5206 + 0x41/0x42)
  - R3: LXMF 1.3.2 Propagation Node deposit + Retrieval/Sync + isSpec132Valid
  - R4: lxst.telephony link & signaling (LXST 0.6.2 STREAM_BALANCED 0x90 fallback + PATH_REQUEST)
  - R5: Zero protocol_violation, invalid_stamp, or ifac_violation in RNS logs
"""

from __future__ import annotations

import argparse
import ast
import hashlib
import json
import socket
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

import RNS
import RNS.vendor.umsgpack as msgpack
import LXMF

try:
    import LXST.Primitives.Telephony as LXST_Telephony
    _SIG = LXST_Telephony.Signalling
    _PROF = LXST_Telephony.Profiles
    LXST_CONSTS = {
        "STATUS_AVAILABLE": _SIG.STATUS_AVAILABLE,
        "STATUS_RINGING": _SIG.STATUS_RINGING,
        "STATUS_ESTABLISHED": _SIG.STATUS_ESTABLISHED,
        "PREFERRED_MODE": _SIG.PREFERRED_MODE,
        "PREFERRED_PROFILE": _SIG.PREFERRED_PROFILE,
        "MODE_FULL_DUPLEX": _PROF.MODE_FULL_DUPLEX,
        "STREAM_BALANCED": _PROF.STREAM_BALANCED,
    }
except ImportError:
    import importlib.metadata
    dist = importlib.metadata.distribution("lxst")
    src = Path(dist.locate_file("LXST/Primitives/Telephony.py")).read_text(encoding="utf-8")
    tree = ast.parse(src)
    vals: dict[str, int] = {}
    def _walk(node: ast.AST) -> None:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            if isinstance(node.value, ast.Constant) and isinstance(node.value.value, int):
                vals[node.targets[0].id] = node.value.value
        for c in ast.iter_child_nodes(node):
            _walk(c)
    _walk(tree)
    LXST_CONSTS = {k: vals[k] for k in ("STATUS_AVAILABLE", "STATUS_RINGING", "STATUS_ESTABLISHED", "PREFERRED_MODE", "PREFERRED_PROFILE", "MODE_FULL_DUPLEX", "STREAM_BALANCED")}


REPO_ROOT = Path(__file__).resolve().parents[2]


def find_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def parse_kv(path: Path) -> dict[str, str]:
    out = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def role_rnsd(port: int, cfg_dir: Path, ready_file: Path, stop_file: Path) -> int:
    RNS.logdest = RNS.LOG_STDOUT
    cfg_dir.mkdir(parents=True, exist_ok=True)
    (cfg_dir / "config").write_text(
        f"""[reticulum]
enable_transport = Yes
share_instance = No

[stamps]
destination_cost = 14.0
destination_value = 15.0
pr_cost = 10.0
pr_value = 10.0
lr_cost = 10.0

[logging]
loglevel = 7

[interfaces]
  [[TCP Server]]
    type = TCPServerInterface
    enabled = Yes
    listen_ip = 127.0.0.1
    listen_port = {port}
""",
        encoding="utf-8",
    )
    ret = RNS.Reticulum(configdir=str(cfg_dir), loglevel=RNS.LOG_EXTREME)
    _ = ret
    tid = RNS.Transport.identity.hash.hex() if RNS.Transport.identity else "none"
    ready_file.write_text(json.dumps({"transport_id": tid}), encoding="utf-8")
    while not stop_file.is_file():
        time.sleep(0.1)
    return 0


def role_py_peer(port: int, cfg_dir: Path, ready_file: Path, kotlin_ready: Path, tx_done: Path, report_file: Path, stop_file: Path) -> int:
    RNS.logdest = RNS.LOG_STDOUT
    cfg_dir.mkdir(parents=True, exist_ok=True)
    (cfg_dir / "config").write_text(
        f"""[reticulum]
enable_transport = No
share_instance = No

[stamps]
destination_cost = 14.0
destination_value = 15.0
pr_cost = 10.0
pr_value = 10.0
lr_cost = 10.0

[logging]
loglevel = 7

[interfaces]
  [[TCP Client]]
    type = TCPClientInterface
    enabled = Yes
    target_host = 127.0.0.1
    target_port = {port}
""",
        encoding="utf-8",
    )
    _ = RNS.Reticulum(configdir=str(cfg_dir), loglevel=RNS.LOG_EXTREME)
    py_id = RNS.Identity()
    router = LXMF.LXMRouter(
        identity=py_id,
        storagepath=str(cfg_dir / "lxmf_storage"),
        propagation_cost=13.0,
        propagation_cost_flexibility=3.0,
        enforce_stamps=False,
    )
    py_deliv = router.register_delivery_identity(py_id, display_name="Python LXMF 1.3.2", stamp_cost=None)
    router.enable_propagation()
    py_pn = router.propagation_destination

    py_tel = RNS.Destination(py_id, RNS.Destination.IN, RNS.Destination.SINGLE, "lxst", "telephony")
    rx_msgs: list[dict] = []
    tel_links: list[int] = []
    lock = threading.Lock()

    def on_lxmf_delivery(message: LXMF.LXMessage) -> None:
        with lock:
            files = message.fields.get(LXMF.FIELD_FILE_ATTACHMENTS, [])
            file_info = [[f[0].decode("utf-8", "ignore") if isinstance(f[0], (bytes, bytearray)) else str(f[0]), hashlib.sha256(f[1]).hexdigest(), len(f[1])] for f in files] if isinstance(files, list) else []
            rx_msgs.append({
                "title": message.title.decode("utf-8", "ignore") if isinstance(message.title, (bytes, bytearray)) else str(message.title),
                "content": message.content.decode("utf-8", "ignore") if isinstance(message.content, (bytes, bytearray)) else str(message.content),
                "has_0x5201": 0x5201 in message.fields,
                "has_0x5203": 0x5203 in message.fields,
                "files": file_info,
            })

    def on_tel_link(link: RNS.Link) -> None:
        with lock:
            tel_links.append(len(tel_links) + 1)
        pkt = msgpack.packb({
            0x00: [
                LXST_CONSTS["STATUS_AVAILABLE"],
                LXST_CONSTS["STATUS_RINGING"],
                LXST_CONSTS["PREFERRED_PROFILE"] + LXST_CONSTS["STREAM_BALANCED"],
                LXST_CONSTS["PREFERRED_MODE"] + LXST_CONSTS["MODE_FULL_DUPLEX"],
                LXST_CONSTS["STATUS_ESTABLISHED"],
            ],
        })
        RNS.Packet(link, pkt).send()

    router.register_delivery_callback(on_lxmf_delivery)
    py_tel.set_link_established_callback(on_tel_link)

    # Announce Python delivery, propagation node (synchronously without NODE_ANNOUNCE_DELAY=20s), and lxst.telephony
    py_deliv.announce()
    py_pn.announce(app_data=router.get_propagation_node_app_data())
    py_tel.announce()

    ready_file.write_text(
        f"py_deliv_hex={py_deliv.hash.hex()}\npy_pn_hex={py_pn.hash.hex()}\npy_tel_hex={py_tel.hash.hex()}\n",
        encoding="utf-8",
    )

    triggered = False
    last_reannounce = time.time()
    direct_msg_ref: LXMF.LXMessage | None = None
    direct_delivered_event = threading.Event()
    while not stop_file.is_file():
        if time.time() - last_reannounce >= 2.0 and not triggered:
            py_deliv.announce()
            py_pn.announce(app_data=router.get_propagation_node_app_data())
            py_tel.announce()
            last_reannounce = time.time()

        if not triggered and kotlin_ready.is_file():
            py_deliv.announce()
            py_pn.announce(app_data=router.get_propagation_node_app_data())
            py_tel.announce()
            k = parse_kv(kotlin_ready)
            c_deliv = bytes.fromhex(k["colibri_deliv_hex"])
            c_tel = bytes.fromhex(k["colibri_tel_hex"])
            c_pub = bytes.fromhex(k["colibri_pub_hex"])
            c_id = RNS.Identity(create_keys=False)
            c_id.load_public_key(c_pub)

            # Wait for natural announce propagation from Colibri, polling path_request sparingly (>= 3s)
            deadline = time.time() + 25.0
            last_deliv_pr = time.time()
            while time.time() < deadline and not RNS.Transport.has_path(c_deliv):
                if time.time() - last_deliv_pr >= 3.0:
                    RNS.Transport.request_path(c_deliv)
                    last_deliv_pr = time.time()
                time.sleep(0.25)

            if RNS.Transport.has_path(c_deliv):
                # Test Python PATH_REQUEST to Colibri lxst.telephony -> verifies CONTEXT_PATH_RESPONSE
                tel_deadline = time.time() + 25.0
                last_tel_pr = 0.0
                while time.time() < tel_deadline and not RNS.Transport.has_path(c_tel):
                    if time.time() - last_tel_pr >= 2.0:
                        RNS.Transport.request_path(c_tel)
                        last_tel_pr = time.time()
                    time.sleep(0.2)

                c_dest = RNS.Destination(c_id, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery")

                # 1. Compute PoW & deposit propagated message first so PoW CPU work never starves direct link delivery
                m_prop = LXMF.LXMessage(
                    c_dest,
                    py_deliv,
                    "Python Propagated Payload for Relais 0.4.0",
                    title="PyProp",
                    desired_method=LXMF.LXMessage.PROPAGATED,
                )
                m_prop.defer_propagation_stamp = False
                p_stamp = m_prop.get_propagation_stamp(router.propagation_stamp_cost)
                raw_lxm_data = msgpack.unpackb(m_prop.propagation_packed)[1][0]
                prop_ok = router.lxmf_propagation(
                    raw_lxm_data,
                    stamp_value=m_prop.propagation_stamp_value,
                    stamp_data=p_stamp,
                )

                # 2. Direct message carrying official FIELD_COMMENT (0x41) + FIELD_CONTINUATION (0x42)
                m_direct = LXMF.LXMessage(
                    c_dest,
                    py_deliv,
                    "Direct message with LXMF 1.3.2 official fields",
                    title="PyReply",
                    desired_method=LXMF.LXMessage.DIRECT,
                    fields={
                        LXMF.FIELD_COMMENT: {LXMF.COMMENT_FOR: bytes.fromhex("aa" * 32)},
                        LXMF.FIELD_CONTINUATION: {LXMF.CONTINUATION_OF: bytes.fromhex("bb" * 32)},
                    },
                )
                direct_msg_ref = m_direct
                m_direct.register_delivery_callback(lambda _msg: direct_delivered_event.set())
                router.handle_outbound(m_direct)

                # Wait via delivery callback event so direct delivery finishes outbound cleanly
                done_wait = time.time() + 25.0
                while (
                    time.time() < done_wait
                    and not direct_delivered_event.is_set()
                    and m_direct.state != LXMF.LXMessage.DELIVERED
                ):
                    direct_delivered_event.wait(timeout=0.1)

                report_data = {
                    "py_tel_path_resolved": RNS.Transport.has_path(c_tel),
                    "py_direct_state": m_direct.state,
                    "py_direct_delivered_cb": direct_delivered_event.is_set(),
                    "py_prop_stored": bool(prop_ok),
                    "py_prop_count": len(router.propagation_entries),
                }
                report_file.write_text(json.dumps(report_data), encoding="utf-8")
                tx_done.write_text("ok", encoding="utf-8")
                triggered = True
        time.sleep(0.1)

    with lock:
        prev = json.loads(report_file.read_text(encoding="utf-8")) if report_file.is_file() else {}
        if direct_msg_ref is not None:
            prev["py_direct_state"] = direct_msg_ref.state
            prev["py_direct_delivered_cb"] = direct_delivered_event.is_set()
        prev["rx_msgs"] = rx_msgs
        prev["tel_links_count"] = len(tel_links)
        prev["final_prop_count"] = len(router.propagation_entries)
        report_file.write_text(json.dumps(prev, indent=2), encoding="utf-8")
    return 0


def resolve_interop_classpath() -> str:
    res = subprocess.run(
        ["./gradlew", "-q", ":relais-lxst:printInteropClasspath", "--no-daemon"],
        cwd=REPO_ROOT,
        text=True,
        capture_output=True,
        check=True,
    )
    for line in res.stdout.splitlines():
        if line.startswith("INTEROP_CP="):
            return line.split("=", 1)[1].strip()
    raise RuntimeError(f"Unable to parse INTEROP_CP from Gradle output:\n{res.stdout}\n{res.stderr}")


def run_orchestrator() -> int:
    port = find_free_port()
    cp = resolve_interop_classpath()
    with tempfile.TemporaryDirectory(prefix="relais_live_interop_") as tmp:
        work = Path(tmp)
        rnsd_dir = work / "rnsd"
        peer_dir = work / "py_peer"
        rnsd_ready = work / "rnsd_ready.json"
        peer_ready = work / "peer_ready.kv"
        kotlin_ready = work / "kotlin_ready.kv"
        tx_done = work / "py_tx_done.flag"
        report_file = work / "peer_report.json"
        stop_file = work / "stop.flag"
        rnsd_log = work / "rnsd.log"
        peer_log = work / "peer.log"

        with rnsd_log.open("w", encoding="utf-8") as rf, peer_log.open("w", encoding="utf-8") as pf:
            p_rnsd = subprocess.Popen(
                [sys.executable, "-u", __file__, "--role", "rnsd", "--port", str(port), "--dir", str(rnsd_dir), "--ready", str(rnsd_ready), "--stop", str(stop_file)],
                stdout=rf, stderr=subprocess.STDOUT, text=True,
            )
            p_peer = None
            try:
                deadline = time.time() + 20.0
                while time.time() < deadline and not rnsd_ready.is_file():
                    if p_rnsd.poll() is not None:
                        raise RuntimeError(f"rnsd exited early:\n{rnsd_log.read_text()}")
                    time.sleep(0.1)
                if not rnsd_ready.is_file():
                    raise TimeoutError("Timed out waiting for rnsd ready")

                p_peer = subprocess.Popen(
                    [sys.executable, "-u", __file__, "--role", "py_peer", "--port", str(port), "--dir", str(peer_dir), "--ready", str(peer_ready), "--kotlin-ready", str(kotlin_ready), "--tx-done", str(tx_done), "--report", str(report_file), "--stop", str(stop_file)],
                    stdout=pf, stderr=subprocess.STDOUT, text=True,
                )
                deadline = time.time() + 20.0
                while time.time() < deadline and not peer_ready.is_file():
                    if p_peer.poll() is not None:
                        raise RuntimeError(f"py_peer exited early:\n{peer_log.read_text()}")
                    time.sleep(0.1)
                if not peer_ready.is_file():
                    raise TimeoutError("Timed out waiting for py_peer ready")

                k_proc = subprocess.run(
                    [
                        "java", "-cp", cp,
                        "fr.sakemaer.relais.reticulum.interop.SpecInteropHarnessMainKt",
                        "--port", str(port),
                        "--workdir", str(work),
                        "--peer-json", str(peer_ready),
                        "--kotlin-ready", str(kotlin_ready),
                        "--py-tx-done", str(tx_done),
                    ],
                    cwd=REPO_ROOT,
                    text=True,
                    capture_output=True,
                    timeout=90,
                )
                print(k_proc.stdout)
                if k_proc.returncode != 0:
                    print(k_proc.stdout, file=sys.stderr)
                    print(k_proc.stderr, file=sys.stderr)
                    print("--- rnsd.log ---\n" + rnsd_log.read_text(encoding="utf-8", errors="ignore"), file=sys.stderr)
                    print("--- peer.log ---\n" + peer_log.read_text(encoding="utf-8", errors="ignore"), file=sys.stderr)
                    return k_proc.returncode
            finally:
                stop_file.write_text("stop", encoding="utf-8")
                if p_peer is not None:
                    try:
                        p_peer.wait(timeout=8)
                    except subprocess.TimeoutExpired:
                        p_peer.kill()
                try:
                    p_rnsd.wait(timeout=8)
                except subprocess.TimeoutExpired:
                    p_rnsd.kill()

        try:
            report = json.loads(report_file.read_text(encoding="utf-8"))
            assert report.get("py_tel_path_resolved") is True, f"Python failed to resolve Relais telephony path: {report}"
            assert (
                report.get("py_direct_state") == LXMF.LXMessage.DELIVERED or report.get("py_direct_delivered_cb") is True
            ), f"Python direct TX failed: {report}"
            assert report.get("py_prop_stored") is True, f"Python failed to store prop msg: {report}"
            assert report.get("tel_links_count", 0) >= 1, f"Python did not receive Relais lxst.telephony link: {report}"
            rx_titles = {m["title"]: m for m in report.get("rx_msgs", [])}
            assert "OppPy" in rx_titles and rx_titles["OppPy"]["has_0x5201"] and rx_titles["OppPy"]["has_0x5203"], f"Missing opportunistic 0x5201/0x5203 RX in Python: {report}"
            assert "DirectPy" in rx_titles and len(rx_titles["DirectPy"]["files"]) == 1 and rx_titles["DirectPy"]["files"][0][2] == 65536, f"Missing 64KB direct resource in Python: {report}"

            # R5: Zero protocol violations or unhandled tracebacks across all Python RNS logs
            for name, lp in (("rnsd.log", rnsd_log), ("peer.log", peer_log)):
                text = lp.read_text(encoding="utf-8", errors="ignore")
                low = text.lower()
                for forbidden in ("protocol_violation", "invalid_stamp", "ifac_violation", "traceback (most recent call last)"):
                    assert forbidden not in low, f"Forbidden error '{forbidden}' found in {name}:\n{text}"
        except AssertionError:
            for name, lp in (("rnsd.log", rnsd_log), ("peer.log", peer_log)):
                if lp.is_file():
                    tail = "\n".join(lp.read_text(encoding="utf-8", errors="ignore").splitlines()[-120:])
                    print(f"--- {name} (tail) ---\n{tail}", file=sys.stderr)
            raise

        print("[PASS] R5: Zero protocol_violation, invalid_stamp, ifac_violation, or tracebacks in RNS 1.6.2 logs")
        print(f"ALL LIVE INTEROP SCENARIOS (R1..R5) PASSED against RNS {RNS.__version__} / LXMF {LXMF.__version__}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--role", default="orchestrator", choices=["orchestrator", "rnsd", "py_peer"])
    parser.add_argument("--port", type=int, default=0)
    parser.add_argument("--dir", type=Path)
    parser.add_argument("--ready", type=Path)
    parser.add_argument("--kotlin-ready", type=Path)
    parser.add_argument("--tx-done", type=Path)
    parser.add_argument("--report", type=Path)
    parser.add_argument("--stop", type=Path)
    args = parser.parse_args()

    if args.role == "rnsd":
        return role_rnsd(args.port, args.dir, args.ready, args.stop)
    if args.role == "py_peer":
        return role_py_peer(args.port, args.dir, args.ready, args.kotlin_ready, args.tx_done, args.report, args.stop)
    return run_orchestrator()


if __name__ == "__main__":
    sys.exit(main())
