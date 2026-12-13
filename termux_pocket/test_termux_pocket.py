#!/usr/bin/env python3
"""Automated verification tests for Lumos Pocket (Termux Zero-Torch Edition)."""

import ast
import sys
import tempfile
import unittest
from pathlib import Path

POCKET_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(POCKET_DIR))

import lumos_pocket_cli as lp  # noqa: E402


class TestTermuxPocket(unittest.TestCase):
    def test_zero_heavy_ml_imports(self):
        """Guarantees zero torch/faiss/numpy/cuda/bwrap imports in mobile CLI."""
        src = (POCKET_DIR / "lumos_pocket_cli.py").read_text(encoding="utf-8")
        tree = ast.parse(src)
        forbidden = {"torch", "faiss", "sentence_transformers", "numpy", "cupy", "vispy", "PyQt6", "tkinter"}
        found = set()
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                for alias in node.names:
                    found.add(alias.name.split(".")[0])
            elif isinstance(node, ast.ImportFrom) and node.module:
                found.add(node.module.split(".")[0])
        self.assertEqual(found & forbidden, set(), f"Forbidden heavy imports found: {found & forbidden}")

    def test_ssrf_airgap_and_lan_policy(self):
        self.assertTrue(lp.validate_endpoint_url("http://127.0.0.1:11434/v1", allow_lan=False)[0])
        self.assertFalse(lp.validate_endpoint_url("http://192.168.1.50:1234/v1", allow_lan=False)[0])
        self.assertTrue(lp.validate_endpoint_url("http://192.168.1.50:1234/v1", allow_lan=True)[0])
        self.assertFalse(lp.validate_endpoint_url("https://api.openai.com/v1", allow_lan=True)[0])
        self.assertFalse(lp.validate_endpoint_url("http://8.8.8.8:1234/v1", allow_lan=True)[0])
        self.assertFalse(lp.validate_endpoint_url("file:///etc/passwd", allow_lan=True)[0])

    def test_fts5_symbol_safe_parity_and_private_compaction(self):
        with tempfile.TemporaryDirectory() as td:
            db = Path(td) / "test_pack.sqlite"
            store = lp.PocketFTS5Store(db)
            try:
                store._conn.execute(
                    "INSERT INTO memory_fts (sector, ledger_idx, text, meta_json) VALUES (?, ?, ?, ?)",
                    ("knowledge", 0, "Patent US11354666B1 Regulus 90.00 deg DreamID:76833f9fe9 doi:10.5281/zenodo.19164088", "{}"),
                )
                store._conn.commit()
                for q in ("US11354666B1", "90.00°", "76833f9fe9", "10.5281/zenodo.19164088"):
                    hits = store.search(q, sector="knowledge", top_k=5)
                    self.assertGreaterEqual(len(hits), 1, f"Missing symbol-safe hit for {q}")

                for i in range(60):
                    store.add_private_note(f"Mobile note #{i} Regulus alignment", lens="lumos")
                cold = Path(td) / "cold.jsonl"
                res = store.compact_private(keep_recent=10, cold_archive_path=cold)
                self.assertEqual(res["compacted"], 50)
                self.assertEqual(res["remaining"], 10)
                self.assertTrue(cold.exists())
            finally:
                store.close()

    def test_ure_vm_tick_360_and_qpop_60_products(self):
        vm = lp.PocketUreVm()
        vm.tick = 359
        res = vm.step("FOLD", "tick_guard")
        self.assertTrue(res["intercepted_360"])
        self.assertEqual(res["tick"], 0)
        self.assertEqual(vm.reflections, 1)

        sectors = [
            lp.LogQuaternion.from_scale_and_unit(1e-200, lp.Quaternion(1, 0, 0, 0)),
            lp.LogQuaternion.from_scale_and_unit(1e+200, lp.Quaternion(0, 1, 0, 0)),
            lp.LogQuaternion.from_scale_and_unit(1e-150, lp.Quaternion(0, 0, 1, 0)),
            lp.LogQuaternion.from_scale_and_unit(1e+150, lp.Quaternion(0, 0, 0, 1)),
        ]
        perms, muls = lp.qpop_prefix_shared_24(sectors)
        self.assertEqual(len(perms), 24)
        self.assertEqual(muls, 60)

    def test_crypto_rfc8439_golay24_and_spcs_merkle(self):
        self.assertTrue(lp.verify_rfc8439_vector())
        key = b"K" * 32
        pkt = lp.pocket_seal_note(key, b"Sovereign mobile note 465Hz")
        self.assertEqual(lp.pocket_open_note(key, pkt), b"Sovereign mobile note 465Hz")

        # Golay G_24 corrects 3 bit flips
        cw = lp.golay24_encode_12bit(0xA5C)
        corrupted = cw ^ (1 << 0) ^ (1 << 7) ^ (1 << 19)
        dec, fixed, ok = lp.golay24_decode_24bit(corrupted)
        self.assertTrue(ok)
        self.assertEqual(fixed, 3)
        self.assertEqual(dec, 0xA5C)

        root1 = lp.spcs_merkle_root([b"a", b"b", b"c"])
        root2 = lp.spcs_merkle_root([b"a", b"b", b"d"])
        self.assertNotEqual(root1, root2)

    def test_v12_associator_reranker_witness_and_sync_ssrf(self):
        cands = [
            {"sector": "knowledge", "index": 0, "text": "Unrelated grocery shopping list apples bananas."},
            {"sector": "knowledge", "index": 1, "text": "Regulus quaternionic hopfion harmonic alignment confirmed."},
            {"sector": "knowledge", "index": 2, "text": "Patent US11354666B1 exact archival entry."},
        ]
        ranked = lp.rerank_associator_pocket(
            cands, "Regulus hopfion US11354666B1", ["quaternionic", "harmonic"], ["regulus", "hopfion"], top_k=3
        )
        idxs = [r["index"] for r in ranked]
        self.assertLess(idxs.index(1), idxs.index(0))

        vm = lp.PocketUreVm()
        w = lp.witness_verify_pocket(vm)
        self.assertTrue(w["all_passed"])
        self.assertEqual(w["stages_passed"], 6)

        ok_blk, msg_blk = lp.push_notes_to_pc_sync("http://8.8.8.8:8765", "tok", [{"note_id": "1", "lens": "lumos", "text": "hi"}])
        self.assertFalse(ok_blk)
        self.assertIn("SSRF BLOCK", msg_blk)

    def test_v13_opcode_aliases_legacy_quarantine_and_c1_probe(self):
        a1 = lp.resolve_legacy_opcode("QCONJ")
        self.assertEqual((a1["canonical"], a1["klein4_plane"], a1["inverse"]), ("FOLD", "RI", True))
        self.assertGreaterEqual(len(lp.LEGACY_OPCODE_ALIASES), 40)

        raw = [
            {"sector": "knowledge", "index": 0, "text": "Exploratory L=0.535233 and K_ELG 9.880e-22"},
            {"sector": "knowledge", "index": 1, "text": "Verified L=0.99627 doi:10.5281/zenodo.25074357"},
        ]
        q = lp.apply_legacy_quarantine_pocket(raw, "What is the Lion Constant?")
        self.assertEqual(q[0]["index"], 1)
        self.assertTrue(q[1]["legacy_quarantined"])
        self.assertIn("[LEGACY-RETIRED:", q[1]["text"])
        self.assertFalse(raw[0]["text"].startswith("[LEGACY-RETIRED:"))

        twelve = [{"sector": "knowledge", "index": i, "text": f"Chunk {i} doi:10.5281/zenodo.25074357 " + ("signal " * 35)} for i in range(12)]
        probe = lp.build_c1_probe_manifest_pocket(twelve)
        self.assertEqual(probe["probe_count"], 12)
        self.assertLess(probe["estimated_tokens"], 700)
        exp = lp.expand_cited_probe_pocket("Verified via [S3] and [S10].", twelve)
        self.assertEqual([e["citation_id"] for e in exp], ["S3", "S10"])

    def test_v13_golay_bytes_syntonic_frame_and_bench_telemetry(self):
        root_b = bytes.fromhex(lp.spcs_merkle_root([b"a", b"b"]))
        enc = bytearray(lp.golay24_encode_bytes_pocket(root_b))
        enc[0] ^= 0b00000101
        enc[1] ^= 0b00000010
        dec, fixed, ok = lp.golay24_decode_bytes_pocket(bytes(enc))
        self.assertTrue(ok)
        self.assertEqual(fixed, 3)
        self.assertEqual(dec, root_b)

        notes = [{"note_id": "t1", "lens": "lumos", "text": "Termux 4-circuit note"}]
        frame, root = lp.build_syntonic_uplink_frame_pocket(notes, "test_psk_secret")
        self.assertEqual(frame["protocol"], "syntonic_4circuit_v1.3")
        self.assertEqual(frame["circuit3_spcs_root"], root)
        ok_blk, msg_blk = lp.push_syntonic_notes_to_pc_sync("http://8.8.8.8:8765", "tok", notes)
        self.assertFalse(ok_blk)
        self.assertIn("SSRF BLOCK", msg_blk)

        bt = lp.validate_bench_telemetry_pocket({
            "tier": 1, "lambda_nm": 1550.0, "slm_angle_deg": 60.0, "c3_contrast": 0.0011,
            "phi3_deg": 4.2, "dop_tot": 0.99, "delta_phi_rad": 0.0004,
            "pressure_torr": 1e-6, "coupler_swapped": True, "temp_c": 21.5,
        })
        self.assertTrue(bt["ok"])
        self.assertEqual(bt["verdict"], "PASS")


if __name__ == "__main__":
    unittest.main(verbosity=2)
