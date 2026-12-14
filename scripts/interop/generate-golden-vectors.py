#!/usr/bin/env python3
"""
Generates deterministic protocol golden vectors directly from unmodified upstream
PyPI packages: rns==1.6.2, lxmf==1.3.2, lxst==0.6.2.

Output: reticulum-core/src/test/resources/spec-golden-vectors.json
"""

from __future__ import annotations

import json
import os
import tempfile
from pathlib import Path

import RNS
import RNS.vendor.umsgpack as msgpack
import LXMF

try:
    import LXST
    import LXST.Primitives.Telephony as LXST_Telephony
    import LXST.Codecs as LXST_Codecs
except ImportError:
    LXST = None
    LXST_Telephony = None
    LXST_Codecs = None


REPO_ROOT = Path(__file__).resolve().parents[2]
OUT_PATH = REPO_ROOT / "reticulum-core" / "src" / "test" / "resources" / "spec-golden-vectors.json"


def _load_lxst_fallback_info() -> dict:
    """Reads LXST version & Telephony constants when native audio deps (pycodec2/numpy) are absent."""
    import ast
    import importlib.metadata

    dist = importlib.metadata.distribution("lxst")
    tel_file = Path(dist.locate_file("LXST/Primitives/Telephony.py"))
    src = tel_file.read_text(encoding="utf-8")
    tree = ast.parse(src)
    vals: dict[str, int] = {}

    def _collect(node: ast.AST) -> None:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            if isinstance(node.value, ast.Constant) and isinstance(node.value.value, int):
                vals[node.targets[0].id] = node.value.value
        for child in ast.iter_child_nodes(node):
            _collect(child)

    _collect(tree)
    return {
        "version": dist.version,
        "status_busy": vals["STATUS_BUSY"],
        "status_rejected": vals["STATUS_REJECTED"],
        "status_calling": vals["STATUS_CALLING"],
        "status_available": vals["STATUS_AVAILABLE"],
        "status_ringing": vals["STATUS_RINGING"],
        "status_connecting": vals["STATUS_CONNECTING"],
        "status_established": vals["STATUS_ESTABLISHED"],
        "preferred_mode": vals["PREFERRED_MODE"],
        "preferred_profile": vals["PREFERRED_PROFILE"],
        "mode_full_duplex": vals["MODE_FULL_DUPLEX"],
        "mode_half_duplex": vals["MODE_HALF_DUPLEX"],
        "profile_quality_medium": vals["QUALITY_MEDIUM"],
        "profile_quality_high": vals["QUALITY_HIGH"],
        "profile_quality_max": vals["QUALITY_MAX"],
        "profile_latency_ultra_low": vals["LATENCY_ULTRA_LOW"],
        "profile_latency_low": vals["LATENCY_LOW"],
        "profile_stream_balanced": vals["STREAM_BALANCED"],
        "profile_stream_high": vals["STREAM_HIGH"],
    }


def main() -> None:
    with tempfile.TemporaryDirectory(prefix="rns_golden_") as tmpdir:
        # Initialize a minimal offline RNS instance in temp dir so Destination/LXMessage work cleanly
        cfg = Path(tmpdir) / "config"
        cfg.write_text("[reticulum]\nenable_transport = False\nshare_instance = No\n", encoding="utf-8")
        _ = RNS.Reticulum(configdir=tmpdir, loglevel=RNS.LOG_CRITICAL)

        # Deterministic 64-byte identities (X25519 prv[32] || Ed25519 prv[32])
        prv_a = bytes((i * 17 + 5) & 0xFF for i in range(64))
        prv_b = bytes((i * 29 + 11) & 0xFF for i in range(64))
        id_a = RNS.Identity(create_keys=False)
        id_a.load_private_key(prv_a)
        id_b = RNS.Identity(create_keys=False)
        id_b.load_private_key(prv_b)

        dest_a = RNS.Destination(id_a, RNS.Destination.IN, RNS.Destination.SINGLE, "lxmf", "delivery")
        dest_b = RNS.Destination(id_b, RNS.Destination.IN, RNS.Destination.SINGLE, "lxmf", "delivery")
        dest_a_prop = RNS.Destination(id_a, RNS.Destination.IN, RNS.Destination.SINGLE, "lxmf", "propagation")
        dest_a_tel = RNS.Destination(id_a, RNS.Destination.IN, RNS.Destination.SINGLE, "lxst", "telephony")
        path_req_hash = RNS.Destination.hash(None, "rnstransport", "path", "request")

        app_data_a = msgpack.packb([b"Alice Golden", 8])
        ann_std = dest_a.announce(app_data=app_data_a, send=False)
        ann_std.pack()
        ann_pr = RNS.Packet(
            dest_a,
            ann_std.data,
            packet_type=RNS.Packet.ANNOUNCE,
            context=RNS.Packet.PATH_RESPONSE,
        )
        ann_pr.pack()

        relay_id = bytes.fromhex("00112233445566778899aabbccddeeff")
        sample_payload = b"Golden packet hash test payload"
        pkt_h1 = RNS.Packet(dest_b, sample_payload, packet_type=RNS.Packet.DATA, context=RNS.Packet.NONE)
        pkt_h1.pack()
        h2_flags = (pkt_h1.raw[0] & 0x0F) | (RNS.Packet.HEADER_2 << 6) | (RNS.Transport.TRANSPORT << 4)
        h2_raw = bytes([h2_flags, 2]) + relay_id + pkt_h1.raw[2:]
        pkt_h2 = RNS.Packet(None, h2_raw)
        pkt_h2.unpack()
        assert pkt_h1.packet_hash == pkt_h2.packet_hash

        sign_input = b"Relais RNS 1.6.2 golden signature check"
        sig_a = id_a.sign(sign_input)
        plain_enc = b"Relais RNS 1.6.2 golden encryption payload"
        cipher_b = id_b.encrypt(plain_enc)

        # LXMF 1.3.2 vectors
        delivery_frac_app_data = msgpack.packb([b"Fractional", 17, 1, 16.5])
        parsed_frac_cost = LXMF.stamp_cost_from_app_data(delivery_frac_app_data)
        pn_app_data_132 = msgpack.packb([
            False,
            1750000000,
            True,
            256,
            1024,
            [16, 3, 18],
            {
                LXMF.PN_META_VERSION: b"1.3.2",
                LXMF.PN_META_NAME: b"Golden PN",
                LXMF.PN_META_IMPL_NAME: b"lxmd",
            },
        ])
        assert LXMF.pn_announce_data_is_valid(pn_app_data_132) is True

        ref_hash = bytes.fromhex("ab" * 32)
        lxm = LXMF.LXMessage(
            dest_b,
            dest_a,
            "Hello from Python LXMF 1.3.2",
            title="Spec Golden",
            fields={
                LXMF.FIELD_REPLY_TO: ref_hash,
                LXMF.FIELD_COMMENT: {LXMF.COMMENT_FOR: ref_hash},
                0x5203: 3,
            },
        )
        lxm.pack()

        # LXST 0.6.2 constants
        if LXST is not None and LXST_Telephony is not None:
            import importlib.metadata
            tel_sig = LXST_Telephony.Signalling
            tel_prof = LXST_Telephony.Profiles
            lxst_block = {
                "version": importlib.metadata.version("lxst"),
                "status_busy": tel_sig.STATUS_BUSY,
                "status_rejected": tel_sig.STATUS_REJECTED,
                "status_calling": tel_sig.STATUS_CALLING,
                "status_available": tel_sig.STATUS_AVAILABLE,
                "status_ringing": tel_sig.STATUS_RINGING,
                "status_connecting": tel_sig.STATUS_CONNECTING,
                "status_established": tel_sig.STATUS_ESTABLISHED,
                "preferred_mode": tel_sig.PREFERRED_MODE,
                "preferred_profile": tel_sig.PREFERRED_PROFILE,
                "mode_full_duplex": tel_prof.MODE_FULL_DUPLEX,
                "mode_half_duplex": tel_prof.MODE_HALF_DUPLEX,
                "profile_quality_medium": tel_prof.QUALITY_MEDIUM,
                "profile_quality_high": tel_prof.QUALITY_HIGH,
                "profile_quality_max": tel_prof.QUALITY_MAX,
                "profile_latency_ultra_low": tel_prof.LATENCY_ULTRA_LOW,
                "profile_latency_low": tel_prof.LATENCY_LOW,
                "profile_stream_balanced": tel_prof.STREAM_BALANCED,
                "profile_stream_high": tel_prof.STREAM_HIGH,
            }
        else:
            lxst_block = _load_lxst_fallback_info()

        vectors = {
            "versions": {
                "rns": RNS.__version__,
                "lxmf": LXMF.__version__,
                "lxst": lxst_block["version"],
            },
            "rns": {
                "mtu": RNS.Reticulum.MTU,
                "header_minsize": RNS.Reticulum.HEADER_MINSIZE,
                "header_maxsize": RNS.Reticulum.HEADER_MAXSIZE,
                "pathfinder_m": RNS.Transport.PATHFINDER_M,
                "max_random_blobs": RNS.Transport.MAX_RANDOM_BLOBS,
                "path_request_dest_hash_hex": path_req_hash.hex(),
                "identity_a_prv_hex": prv_a.hex(),
                "identity_a_pub_hex": id_a.get_public_key().hex(),
                "identity_a_hash_hex": id_a.hash.hex(),
                "identity_b_prv_hex": prv_b.hex(),
                "identity_b_pub_hex": id_b.get_public_key().hex(),
                "identity_b_hash_hex": id_b.hash.hex(),
                "dest_a_lxmf_delivery_hex": dest_a.hash.hex(),
                "dest_b_lxmf_delivery_hex": dest_b.hash.hex(),
                "dest_a_lxmf_propagation_hex": dest_a_prop.hash.hex(),
                "dest_a_lxst_telephony_hex": dest_a_tel.hash.hex(),
                "announce_standard_raw_hex": ann_std.raw.hex(),
                "announce_standard_hash_hex": ann_std.packet_hash.hex(),
                "announce_path_response_raw_hex": ann_pr.raw.hex(),
                "packet_h1_raw_hex": pkt_h1.raw.hex(),
                "packet_h2_raw_hex": pkt_h2.raw.hex(),
                "packet_shared_hash_hex": pkt_h1.packet_hash.hex(),
                "packet_h2_hash_hex": pkt_h2.packet_hash.hex(),
                "sign_input_hex": sign_input.hex(),
                "signature_a_hex": sig_a.hex(),
                "plaintext_hex": plain_enc.hex(),
                "ciphertext_for_b_hex": cipher_b.hex(),
            },
            "lxmf": {
                "fields": {
                    "FIELD_EMBEDDED_LXMS": LXMF.FIELD_EMBEDDED_LXMS,
                    "FIELD_TELEMETRY": LXMF.FIELD_TELEMETRY,
                    "FIELD_TELEMETRY_STREAM": LXMF.FIELD_TELEMETRY_STREAM,
                    "FIELD_ICON_APPEARANCE": LXMF.FIELD_ICON_APPEARANCE,
                    "FIELD_FILE_ATTACHMENTS": LXMF.FIELD_FILE_ATTACHMENTS,
                    "FIELD_IMAGE": LXMF.FIELD_IMAGE,
                    "FIELD_AUDIO": LXMF.FIELD_AUDIO,
                    "FIELD_THREAD": LXMF.FIELD_THREAD,
                    "FIELD_COMMANDS": LXMF.FIELD_COMMANDS,
                    "FIELD_RESULTS": LXMF.FIELD_RESULTS,
                    "FIELD_GROUP": LXMF.FIELD_GROUP,
                    "FIELD_TICKET": LXMF.FIELD_TICKET,
                    "FIELD_EVENT": LXMF.FIELD_EVENT,
                    "FIELD_RNR_REFS": LXMF.FIELD_RNR_REFS,
                    "FIELD_RENDERER": LXMF.FIELD_RENDERER,
                    "FIELD_REPLY_TO": LXMF.FIELD_REPLY_TO,
                    "FIELD_REPLY_QUOTE": LXMF.FIELD_REPLY_QUOTE,
                    "FIELD_REACTION": LXMF.FIELD_REACTION,
                    "FIELD_COMMENT": LXMF.FIELD_COMMENT,
                    "COMMENT_FOR": LXMF.COMMENT_FOR,
                    "FIELD_CONTINUATION": LXMF.FIELD_CONTINUATION,
                    "CONTINUATION_OF": LXMF.CONTINUATION_OF,
                    "FIELD_CUSTOM_TYPE": LXMF.FIELD_CUSTOM_TYPE,
                    "FIELD_CUSTOM_DATA": LXMF.FIELD_CUSTOM_DATA,
                    "FIELD_CUSTOM_META": LXMF.FIELD_CUSTOM_META,
                    "FIELD_NON_SPECIFIC": LXMF.FIELD_NON_SPECIFIC,
                    "FIELD_DEBUG": LXMF.FIELD_DEBUG,
                },
                "pn_meta_version": LXMF.PN_META_VERSION,
                "pn_meta_name": LXMF.PN_META_NAME,
                "pn_meta_impl_name": LXMF.PN_META_IMPL_NAME,
                "sf_compression": LXMF.LXMF.SF_COMPRESSION,
                "delivery_app_data_fractional_hex": delivery_frac_app_data.hex(),
                "delivery_parsed_stamp_cost": float(parsed_frac_cost),
                "pn_app_data_132_hex": pn_app_data_132.hex(),
                "lxm_packed_hex": lxm.packed.hex(),
                "lxm_opportunistic_bytes_hex": lxm.packed[16:].hex(),
                "lxm_hash_hex": lxm.hash.hex(),
                "lxm_timestamp": float(lxm.timestamp),
            },
            "lxst": lxst_block,
        }

        OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
        OUT_PATH.write_text(json.dumps(vectors, indent=2) + "\n", encoding="utf-8")
        print(f"Generated {OUT_PATH} for RNS {vectors['versions']['rns']}, LXMF {vectors['versions']['lxmf']}, LXST {vectors['versions']['lxst']}")


if __name__ == "__main__":
    main()
