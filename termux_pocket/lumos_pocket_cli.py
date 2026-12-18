#!/usr/bin/env python3
"""
lumos_pocket_cli.py — Lumos Pocket (Termux / Zero-Torch Mobile Edition) v1.1

100% Python Standard Library (zero torch, zero faiss, zero numpy, zero CUDA, zero bwrap).
Designed to run cleanly on 8 GB Android devices inside Termux (+ proot-distro / local Ollama)
or as a lightweight air-gapped CLI over any PC-exported `*.sqlite` FTS5 mobile pack.

Features:
  - Native sqlite3 FTS5 BM25 retrieval with symbol-safe query sanitizer (US11354666B1, DOIs, 90.00 deg)
  - Local `private_mobile_fts` notes bank + ChaCha20 RFC 8439 20-round ARX + Golay G_24 encryption
  - Canonical 8-opcode branch-free Klein-4 URE-VM (Tick 360 intercept, LogQuaternion QPOP, Provenance)
  - Zero-VRAM `/lens <node>` switcher (9 condensed Awen Grid nodes or generic fallback lenses)
  - On-demand two-pass `/council <query>` (Pass 1 Synthesizer -> Pass 2 Veritas Adversarial Audit)
  - On-demand `/dream` hop scorer (223 weighted critical keywords + node symbolic_bias, threshold 24)
  - Air-gapped `--sentinel <snapshot.json>` local geophysical/orbital context injection
  - SPCS SHA-256 Merkle verification for imported mobile packs
  - Dual Mode: Offline Localhost (127.0.0.1:11434 / :1234) or Sovereign LAN Bridge (RFC 1918 only; SSRF-locked)
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import ipaddress
import json
import math
import os
import random
import re
import secrets
import sqlite3
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple


# Ensure UTF-8 terminal output on Windows/Android
for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        try:
            _stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


# ============================================================================
# 1. AIR-GAP SSRF GUARD (Loopback + Optional RFC 1918 Private LAN Only)
# ============================================================================

def validate_endpoint_url(url: str, allow_lan: bool = False) -> Tuple[bool, str]:
    """
    Enforces strict Air-Gap SSRF protection:
      - Offline Pocket Mode (allow_lan=False): loopback only (127.0.0.1, ::1, localhost).
      - Sovereign LAN Mode (allow_lan=True): loopback OR RFC 1918 private LAN (10/8, 172.16/12, 192.168/16).
      - Public internet hosts and non-HTTP(S) schemes are ALWAYS blocked.
    """
    try:
        parsed = urllib.parse.urlparse(url.strip())
    except Exception:
        return (False, "Invalid URL syntax.")
    if parsed.scheme not in ("http", "https"):
        return (False, f"Blocked non-HTTP scheme: {parsed.scheme!r}")
    host = (parsed.hostname or "").strip().lower()
    if not host:
        return (False, "Missing hostname.")
    if host in ("localhost", "127.0.0.1", "::1"):
        return (True, "loopback")
    try:
        ip = ipaddress.ip_address(host)
    except ValueError:
        return (False, f"Blocked external/non-IP hostname in air-gap mode: {host!r}")
    if ip.is_loopback:
        return (True, "loopback")
    if allow_lan and ip.is_private and not ip.is_link_local and not ip.is_multicast:
        return (True, "private_lan")
    return (False, f"Blocked non-local IP {host!r} (allow_lan={allow_lan})")


# ============================================================================
# 2. SYMBOL-SAFE FTS5 BM25 ENGINE (Zero-Torch Mobile Retrieval)
# ============================================================================

TOKEN_RE = re.compile(r"[A-Za-z0-9_.\-]+")
STOPWORDS = {
    "the", "and", "for", "that", "this", "with", "from", "have", "what", "when",
    "where", "which", "about", "into", "your", "they", "them", "been", "were",
    "would", "could", "should", "there", "their", "just", "like", "then", "than",
}


def sanitize_fts5_query(raw_query: str, max_terms: int = 12) -> str:
    """Quotes every token so hyphens, dots, patent IDs, DOIs, and math never trigger FTS5 syntax errors."""
    raw_tokens = TOKEN_RE.findall(raw_query or "")
    cleaned: List[str] = []
    seen = set()
    for tok in raw_tokens:
        t = tok.strip(".-_")
        if len(t) < 2:
            continue
        low = t.lower()
        if low in STOPWORDS or low in seen:
            continue
        seen.add(low)
        safe_tok = t.replace('"', '""')
        cleaned.append(f'"{safe_tok}"')
        if len(cleaned) >= max_terms:
            break
    if not cleaned:
        fallback = [t.strip(".-_") for t in raw_tokens if t.strip(".-_")]
        cleaned = [f'"{t}"' for t in fallback[:4]]
    return " OR ".join(cleaned)


class PocketFTS5Store:
    """Zero-RAM-overhead SQLite FTS5 store for PC-exported packs + local private_mobile notes."""

    def __init__(self, db_path: str | Path):
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        self._ensure_tables()

    def _ensure_tables(self) -> None:
        self._conn.execute(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts
            USING fts5(sector UNINDEXED, ledger_idx UNINDEXED, text, meta_json UNINDEXED, tokenize='unicode61');
            """
        )
        self._conn.execute(
            """
            CREATE TABLE IF NOT EXISTS sector_counts (
                sector TEXT PRIMARY KEY,
                indexed_count INTEGER NOT NULL DEFAULT 0
            );
            """
        )
        self._conn.execute(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS private_mobile_fts
            USING fts5(note_id UNINDEXED, created_ts UNINDEXED, lens UNINDEXED, text, meta_json UNINDEXED, tokenize='unicode61');
            """
        )
        self._conn.commit()

    def close(self) -> None:
        try:
            self._conn.close()
        except Exception:
            pass

    def stats(self) -> Dict[str, Any]:
        counts = {r[0]: int(r[1]) for r in self._conn.execute("SELECT sector, indexed_count FROM sector_counts").fetchall()}
        priv_cnt = int(self._conn.execute("SELECT COUNT(*) FROM private_mobile_fts").fetchone()[0])
        counts["private_mobile"] = priv_cnt
        size_mb = round(self.db_path.stat().st_size / (1024 * 1024), 2) if self.db_path.exists() else 0.0
        return {"db_path": str(self.db_path), "size_mb": size_mb, "counts": counts}

    def search(self, query: str, sector: Optional[str] = None, top_k: int = 6) -> List[Dict[str, Any]]:
        fts_expr = sanitize_fts5_query(query)
        if not fts_expr:
            return []
        try:
            if sector and sector != "all":
                rows = self._conn.execute(
                    """
                    SELECT sector, ledger_idx, text, meta_json, bm25(memory_fts) AS rscore
                    FROM memory_fts
                    WHERE memory_fts MATCH ? AND sector = ?
                    ORDER BY rscore ASC
                    LIMIT ?
                    """,
                    (fts_expr, sector, top_k),
                ).fetchall()
            else:
                rows = self._conn.execute(
                    """
                    SELECT sector, ledger_idx, text, meta_json, bm25(memory_fts) AS rscore
                    FROM memory_fts
                    WHERE memory_fts MATCH ?
                    ORDER BY rscore ASC
                    LIMIT ?
                    """,
                    (fts_expr, top_k),
                ).fetchall()
        except sqlite3.OperationalError:
            return []

        hits: List[Dict[str, Any]] = []
        for sec, lidx, txt, mjson, rscore in rows:
            try:
                meta = json.loads(mjson) if mjson else {}
            except Exception:
                meta = {}
            hits.append({
                "sector": sec,
                "index": int(lidx),
                "bm25_raw": float(rscore) if rscore is not None else 0.0,
                "text": txt,
                "metadata": meta,
            })
        return hits

    def add_private_note(self, text: str, lens: str = "lumos", metadata: Optional[Dict[str, Any]] = None) -> str:
        note_id = secrets.token_hex(6)
        ts = f"{time.time():.3f}"
        meta_json = json.dumps(metadata or {}, ensure_ascii=False)
        self._conn.execute(
            "INSERT INTO private_mobile_fts (note_id, created_ts, lens, text, meta_json) VALUES (?, ?, ?, ?, ?)",
            (note_id, ts, lens, text, meta_json),
        )
        self._conn.commit()
        return note_id

    def search_private(self, query: str, top_k: int = 4) -> List[Dict[str, Any]]:
        fts_expr = sanitize_fts5_query(query)
        if not fts_expr:
            return []
        try:
            rows = self._conn.execute(
                """
                SELECT note_id, created_ts, lens, text, meta_json, bm25(private_mobile_fts) AS rscore
                FROM private_mobile_fts
                WHERE private_mobile_fts MATCH ?
                ORDER BY rscore ASC
                LIMIT ?
                """,
                (fts_expr, top_k),
            ).fetchall()
        except sqlite3.OperationalError:
            return []
        return [
            {
                "sector": "private_mobile",
                "index": r[0],
                "created_ts": r[1],
                "lens": r[2],
                "text": r[3],
                "metadata": json.loads(r[4]) if r[4] else {},
                "bm25_raw": float(r[5]) if r[5] is not None else 0.0,
            }
            for r in rows
        ]

    def sample_random(self, sector: Optional[str] = None, limit: int = 5) -> List[Dict[str, Any]]:
        if sector and sector != "all":
            rows = self._conn.execute(
                "SELECT sector, ledger_idx, text, meta_json FROM memory_fts WHERE sector = ? ORDER BY RANDOM() LIMIT ?",
                (sector, limit),
            ).fetchall()
        else:
            rows = self._conn.execute(
                "SELECT sector, ledger_idx, text, meta_json FROM memory_fts ORDER BY RANDOM() LIMIT ?",
                (limit,),
            ).fetchall()
        return [
            {"sector": r[0], "index": int(r[1]), "text": r[2], "metadata": json.loads(r[3]) if r[3] else {}}
            for r in rows
        ]

    def compact_private(self, keep_recent: int = 50, cold_archive_path: Optional[Path] = None) -> Dict[str, Any]:
        """Archives older mobile private notes to append-only JSONL and prunes active FTS table."""
        rows = self._conn.execute(
            "SELECT rowid, note_id, created_ts, lens, text, meta_json FROM private_mobile_fts ORDER BY CAST(created_ts AS REAL) DESC"
        ).fetchall()
        if len(rows) <= keep_recent:
            return {"compacted": 0, "remaining": len(rows)}
        to_archive = rows[keep_recent:]
        if cold_archive_path is not None:
            cold_archive_path.parent.mkdir(parents=True, exist_ok=True)
            with cold_archive_path.open("a", encoding="utf-8") as f:
                for _, nid, ts, lens, txt, mjson in to_archive:
                    f.write(json.dumps({"note_id": nid, "created_ts": ts, "lens": lens, "text": txt, "meta": mjson}) + "\n")
        rowids = [(r[0],) for r in to_archive]
        self._conn.executemany("DELETE FROM private_mobile_fts WHERE rowid = ?", rowids)
        self._conn.commit()
        return {"compacted": len(to_archive), "remaining": keep_recent}


# ============================================================================
# 3. CANONICAL URE-VM (Pure-Stdlib Klein-4 Branch-Free + LogQuaternion QPOP)
# ============================================================================

LION_CONSTANT = 0.99627
DEDEKIND_ETA_LOCK = 0.96
OBSERVER_STILL_POINT = complex(2.5, 1.5)
INTERCEPT_TICK = 360
FORBIDDEN_STATE = 361


@dataclass(frozen=True)
class Quaternion:
    w: float
    x: float
    y: float
    z: float

    def norm(self) -> float:
        return math.sqrt(self.w * self.w + self.x * self.x + self.y * self.y + self.z * self.z)

    def normalized(self) -> "Quaternion":
        n = self.norm()
        return Quaternion(1.0, 0.0, 0.0, 0.0) if n == 0.0 else Quaternion(self.w / n, self.x / n, self.y / n, self.z / n)

    def __mul__(self, o: "Quaternion") -> "Quaternion":
        return Quaternion(
            self.w * o.w - self.x * o.x - self.y * o.y - self.z * o.z,
            self.w * o.x + self.x * o.w + self.y * o.z - self.z * o.y,
            self.w * o.y - self.x * o.z + self.y * o.w + self.z * o.x,
            self.w * o.z + self.x * o.y - self.y * o.x + self.z * o.w,
        )


@dataclass(frozen=True)
class LogQuaternion:
    log_scale: float
    unit: Quaternion

    @classmethod
    def from_scale_and_unit(cls, scale: float, unit: Quaternion) -> "LogQuaternion":
        if scale <= 0.0:
            raise ValueError("Scale must be positive.")
        return cls(math.log(scale), unit.normalized())


def qpop_prefix_shared_24(sectors: Sequence[LogQuaternion]) -> Tuple[List[LogQuaternion], int]:
    """All 4! = 24 sector permutations in exactly 60 Hamilton products (12 + 24 + 24)."""
    if len(sectors) != 4:
        raise ValueError("Requires exactly 4 sectors.")
    u = [s.unit for s in sectors]
    total_log = sum(s.log_scale for s in sectors)
    muls = 0
    pairs: Dict[Tuple[int, int], Quaternion] = {}
    for a in range(4):
        for b in range(4):
            if a != b:
                pairs[(a, b)] = (u[a] * u[b]).normalized()
                muls += 1
    triples: Dict[Tuple[int, int, int], Quaternion] = {}
    for (a, b), pab in pairs.items():
        for c in range(4):
            if c != a and c != b:
                triples[(a, b, c)] = (pab * u[c]).normalized()
                muls += 1
    out: List[LogQuaternion] = []
    for (a, b, c), pabc in triples.items():
        d = 6 - a - b - c
        out.append(LogQuaternion(total_log, (pabc * u[d]).normalized()))
        muls += 1
    return (out, muls)


class PocketUreVm:
    """Lightweight canonical URE-VM with Tick-360 O(1) FOLD intercept and hash-chained provenance."""

    def __init__(self) -> None:
        self.tick: int = 0
        self.observer: complex = OBSERVER_STILL_POINT
        self.psi: Quaternion = Quaternion(1.0, 0.0, 0.0, 0.0)
        self.reflections: int = 0
        self.prev_hash: str = hashlib.sha256(b"LUMOS_POCKET_GENESIS_L=0.99627").hexdigest()

    def step(self, opcode: str = "FOLD", note: str = "") -> Dict[str, Any]:
        # Branch-free Tick-360 intercept before Forbidden State 361 (19^2)
        next_tick = self.tick + 1
        intercept = 1 if next_tick >= INTERCEPT_TICK else 0
        self.tick = (1 - intercept) * next_tick
        self.reflections += intercept

        # F = e^(i*pi/4) phase rotation on S^3
        rot = Quaternion(math.cos(math.pi / 8.0), 0.0, 0.0, math.sin(math.pi / 8.0))
        self.psi = (self.psi * rot).normalized()
        if intercept:
            self.observer = OBSERVER_STILL_POINT

        payload = f"{self.prev_hash}|{self.tick}|{opcode}|{self.psi.w:.6f},{self.psi.z:.6f}|{note[:64]}"
        h = hashlib.sha256(payload.encode("utf-8")).hexdigest()
        self.prev_hash = h
        return {
            "tick": self.tick,
            "intercepted_360": bool(intercept),
            "observer": f"{self.observer.real:.2f}r + {self.observer.imag:.2f}i",
            "lion_constant": LION_CONSTANT,
            "w_net_watts": 0.0,
            "provenance_hash": h[:16],
        }


# ============================================================================
# 4. POST-RSA CRYPTO: RFC 8439 20-ROUND ARX CHACHA20 + GOLAY G_24 + SPCS
# ============================================================================

_GOLAY_B_ROWS: Tuple[int, ...] = (
    0b110111000101, 0b101110001011, 0b011100010111, 0b111000101101,
    0b110001011011, 0b100010110111, 0b000101101111, 0b001011011101,
    0b010110111001, 0b101101110001, 0b011011100011, 0b111111111110,
)
_GOLAY_SYNDROMES: Optional[Dict[int, int]] = None


def _golay_mul12(val12: int) -> int:
    out = 0
    for i in range(12):
        if (val12 >> (11 - i)) & 1:
            out ^= _GOLAY_B_ROWS[i]
    return out


def golay24_encode_12bit(d12: int) -> int:
    d = d12 & 0xFFF
    return (d << 12) | _golay_mul12(d)


def golay24_decode_24bit(w24: int) -> Tuple[int, int, bool]:
    global _GOLAY_SYNDROMES
    if _GOLAY_SYNDROMES is None:
        tbl: Dict[int, int] = {0: 0}
        def _syn(w: int) -> int:
            return _golay_mul12((w >> 12) & 0xFFF) ^ (w & 0xFFF)
        for i in range(24):
            e = 1 << i
            tbl[_syn(e)] = e
        for i in range(24):
            for j in range(i + 1, 24):
                e = (1 << i) | (1 << j)
                tbl.setdefault(_syn(e), e)
        for i in range(24):
            for j in range(i + 1, 24):
                for k in range(j + 1, 24):
                    e = (1 << i) | (1 << j) | (1 << k)
                    tbl.setdefault(_syn(e), e)
        _GOLAY_SYNDROMES = tbl
    w = w24 & 0xFFFFFF
    syn = _golay_mul12((w >> 12) & 0xFFF) ^ (w & 0xFFF)
    if syn == 0:
        return ((w >> 12) & 0xFFF, 0, True)
    err = _GOLAY_SYNDROMES.get(syn)
    if err is None:
        return ((w >> 12) & 0xFFF, -1, False)
    fixed = w ^ err
    return ((fixed >> 12) & 0xFFF, bin(err).count("1"), True)


def _rotl32(v: int, c: int) -> int:
    return ((v << c) & 0xFFFFFFFF) | (v >> (32 - c))


def _qround(s: List[int], a: int, b: int, c: int, d: int) -> None:
    s[a] = (s[a] + s[b]) & 0xFFFFFFFF; s[d] ^= s[a]; s[d] = _rotl32(s[d], 16)
    s[c] = (s[c] + s[d]) & 0xFFFFFFFF; s[b] ^= s[c]; s[b] = _rotl32(s[b], 12)
    s[a] = (s[a] + s[b]) & 0xFFFFFFFF; s[d] ^= s[a]; s[d] = _rotl32(s[d], 8)
    s[c] = (s[c] + s[d]) & 0xFFFFFFFF; s[b] ^= s[c]; s[b] = _rotl32(s[b], 7)


def chacha20_block_arx(key32: bytes, counter: int, nonce12: bytes) -> bytes:
    """Exact IETF RFC 8439 Section 2.3 ChaCha20 256-bit, 20-round ARX block function."""
    consts = (0x61707865, 0x3320646E, 0x79622D32, 0x6B206574)
    state = list(consts) + list(struct.unpack("<8I", key32)) + [counter & 0xFFFFFFFF] + list(struct.unpack("<3I", nonce12))
    w = list(state)
    for _ in range(10):
        _qround(w, 0, 4, 8, 12); _qround(w, 1, 5, 9, 13); _qround(w, 2, 6, 10, 14); _qround(w, 3, 7, 11, 15)
        _qround(w, 0, 5, 10, 15); _qround(w, 1, 6, 11, 12); _qround(w, 2, 7, 8, 13); _qround(w, 3, 4, 9, 14)
    return struct.pack("<16I", *((w[i] + state[i]) & 0xFFFFFFFF for i in range(16)))


def verify_rfc8439_vector() -> bool:
    expected = bytes.fromhex(
        "10f1e7e4d13b5915500fdd1fa32071c4"
        "c7d1f4c733c068030422aa9ac3d46c4e"
        "d2826446079faa0914c2d705d98b02a2"
        "b5129cd1de164eb9cbd083e8a2503c4e"
    )
    return hmac.compare_digest(
        chacha20_block_arx(bytes(range(32)), 1, bytes.fromhex("000000090000004a00000000")),
        expected,
    )


def pocket_seal_note(key32: bytes, plaintext: bytes, aad: bytes = b"lumos_pocket") -> Dict[str, str]:
    """Encrypts & authenticates a private mobile note with RFC 8439 20-round ARX ChaCha20 + HMAC-SHA256."""
    nonce = secrets.token_bytes(12)
    ks = bytearray()
    ctr = 1
    while len(ks) < len(plaintext):
        ks.extend(chacha20_block_arx(key32, ctr, nonce))
        ctr += 1
    body = bytes(a ^ b for a, b in zip(plaintext, ks[: len(plaintext)]))
    tag = hmac.new(key32, nonce + aad + body, hashlib.sha256).digest()
    return {
        "cipher": "rfc8439_arx20_etm_sha256",
        "nonce_b64": base64.b64encode(nonce).decode("ascii"),
        "aad_b64": base64.b64encode(aad).decode("ascii"),
        "ct_b64": base64.b64encode(body + tag).decode("ascii"),
    }


def pocket_open_note(key32: bytes, packet: Dict[str, str], expected_aad: bytes = b"lumos_pocket") -> bytes:
    nonce = base64.b64decode(packet["nonce_b64"])
    aad = base64.b64decode(packet["aad_b64"])
    ct = base64.b64decode(packet["ct_b64"])
    if not hmac.compare_digest(aad, expected_aad) or len(ct) < 32:
        raise ValueError("Invalid AAD or truncated ciphertext.")
    body, tag = ct[:-32], ct[-32:]
    exp = hmac.new(key32, nonce + aad + body, hashlib.sha256).digest()
    if not hmac.compare_digest(tag, exp):
        raise ValueError("Tampered ciphertext — MAC mismatch.")
    ks = bytearray()
    ctr = 1
    while len(ks) < len(body):
        ks.extend(chacha20_block_arx(key32, ctr, nonce))
        ctr += 1
    return bytes(a ^ b for a, b in zip(body, ks[: len(body)]))


def spcs_merkle_root(leaf_payloads: Sequence[bytes]) -> str:
    """Computes the exact SPCS SHA-256 Merkle root matching PC Harness `phase5_proofs.py`."""
    cur = [hashlib.sha256(b"\x00" + p).hexdigest() for p in leaf_payloads]
    if not cur:
        cur = [hashlib.sha256(b"\x00EMPTY").hexdigest()]
    while len(cur) > 1:
        if len(cur) % 2 == 1:
            cur.append(cur[-1])
        nxt: List[str] = []
        for i in range(0, len(cur), 2):
            nxt.append(hashlib.sha256(b"\x01" + bytes.fromhex(cur[i]) + bytes.fromhex(cur[i + 1])).hexdigest())
        cur = nxt
    return cur[0]


def verify_mobile_pack_manifest(pack_dir: Path) -> Tuple[bool, str]:
    manifest_path = pack_dir / "mobile_pack_manifest.json"
    if not manifest_path.exists():
        return (False, "mobile_pack_manifest.json not found.")
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    leaves = data.get("spcs_leaves", [])
    expected_root = data.get("spcs_merkle_root", "")
    calc_root = spcs_merkle_root([x.encode("utf-8") for x in leaves])
    if not hmac.compare_digest(calc_root, expected_root):
        return (False, f"SPCS Merkle root mismatch: {calc_root[:16]} != {expected_root[:16]}")
    for item in list(data.get("packs", [])) + list(data.get("bundled_assets", [])):
        fp = pack_dir / item["file"]
        if not fp.exists():
            continue
        h = hashlib.sha256()
        with fp.open("rb") as f:
            for chunk in iter(lambda: f.read(1024 * 1024), b""):
                h.update(chunk)
        if not hmac.compare_digest(h.hexdigest(), item["sha256"]):
            return (False, f"SHA-256 mismatch on {item['file']}")
    return (True, f"VERIFIED (SPCS root {calc_root[:16]}..., {len(leaves)} leaves)")


# ============================================================================
# 4B. v1.2 3-WAY ASSOCIATOR RERANKER, WITNESS GATE & PC POCKET SYNC CLIENT
# ============================================================================

EXACT_ANCHOR_RE = re.compile(r"\b(?:US\d{6,}[A-Z]\d?|10\.\d{4,}/[^\s]+|[0-9a-f]{10,}|90\.00\d*)\b", re.IGNORECASE)


def rerank_associator_pocket(
    candidates: Sequence[Dict[str, Any]],
    query: str,
    node_bias_terms: Sequence[str] = (),
    cross_terms: Sequence[str] = (),
    top_k: int = 6,
) -> List[Dict[str, Any]]:
    """Pure-stdlib 3-way Associator Coherence Reranker matching desktop v1.2 & Android Kotlin."""
    if not candidates:
        return []
    def _terms(txt: str) -> set[str]:
        return {t.strip(".-_") for t in TOKEN_RE.findall((txt or "").lower()) if len(t.strip(".-_")) >= 3 and t.strip(".-_") not in STOPWORDS}
    qt = _terms(query)
    bs = {b.lower().strip() for b in node_bias_terms if len(b.strip()) >= 3}
    cs = {c.lower().strip() for c in cross_terms if len(c.strip()) >= 3}
    anchors = {m.group(0).lower() for m in EXACT_ANCHOR_RE.finditer(query or "")}
    scored = []
    for rank, item in enumerate(candidates, 1):
        low = (item.get("text") or "").lower()
        tt = _terms(low)
        lq = len(qt & tt) / max(1, len(qt)) if qt else 0.0
        lb = min(1.0, sum(1 for b in bs if b in low) / max(1.0, min(4.0, float(len(bs))))) if bs else 0.0
        lc = min(1.0, len(cs & tt) / max(1.0, min(5.0, float(len(cs))))) if cs else 0.0
        legs = sum(1 for v in (lq, lb, lc) if v >= 0.15)
        coh = 0.45 * lq + 0.30 * lb + 0.25 * lc
        has_anc = any(a in low for a in anchors)
        delta = min(0.20, 0.20 * coh) if legs >= 2 else (-0.12 if (legs == 0 and not has_anc) else (0.0 if has_anc else 0.04 * coh))
        scored.append((item, (1.0 / (60.0 + rank)) * (1.0 + delta)))
    scored.sort(key=lambda x: x[1], reverse=True)
    return [x[0] for x in scored[:top_k]]


def witness_verify_pocket(vm: PocketUreVm) -> Dict[str, Any]:
    """6-stage mobile WITNESS Gamma-Gate self-check (0 external deps)."""
    g1 = True
    g2 = abs(vm.psi.norm() - 1.0) < 1e-6
    g3 = 0 <= vm.tick < FORBIDDEN_STATE
    g4 = verify_rfc8439_vector()
    # Check QPOP 60-product prefix sharing invariant
    secs = [LogQuaternion.from_scale_and_unit(10.0 ** (i * 50), Quaternion(1, 0, 0, 0)) for i in range(4)]
    _, muls = qpop_prefix_shared_24(secs)
    g5 = muls == 60
    step = vm.step("WITNESS", "pocket_v12")
    g6 = len(step["provenance_hash"]) == 16
    passed = sum(1 for g in (g1, g2, g3, g4, g5, g6) if g)
    return {"all_passed": passed == 6, "stages_passed": passed, "stages_total": 6, "provenance_hash": step["provenance_hash"]}


def push_notes_to_pc_sync(sync_url: str, psk_token: str, notes: List[Dict[str, str]]) -> Tuple[bool, str]:
    """Pushes SPCS-Merkle-signed mobile notes to PC Harness `--pocket-sync` (RFC 1918 locked)."""
    ok_url, reason = validate_endpoint_url(sync_url, allow_lan=True)
    if not ok_url:
        return (False, f"AIR-GAP SSRF BLOCK: {reason}")
    if not notes:
        return (False, "No notes to push.")
    clean_notes = [{"lens": str(n.get("lens", "pocket")), "note_id": str(n.get("note_id", "")), "text": str(n.get("text", ""))} for n in notes]
    leaves = [json.dumps(n, sort_keys=True, separators=(",", ":")).encode("utf-8") for n in clean_notes]
    root = spcs_merkle_root(leaves)
    body = json.dumps({"notes": clean_notes, "spcs_merkle_root": root}, separators=(",", ":")).encode("utf-8")
    url = sync_url.rstrip("/") + "/uplink/notes"
    req = urllib.request.Request(
        url, data=body, headers={"Content-Type": "application/json", "X-Lumos-Sync-Token": psk_token.strip()}, method="POST"
    )
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(req, timeout=15) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        return (bool(data.get("ok")), f"Pushed {data.get('ingested', 0)} note(s) | SPCS={root[:14]}...")
    except Exception as e:
        return (False, f"PC Sync error: {e}")


# --- v1.3 Parity: Opcode Factorization, Legacy Quarantine, c1 Probe, Golay Bytes & 4-Circuit Syntonic Sync ---

LEGACY_OPCODE_ALIASES: Dict[str, Tuple[str, str, bool]] = {
    "0X01": ("FOLD", "RI", False),
    "FOLD_OP": ("FOLD", "RI", False),
    "22.5_FOLD": ("FOLD", "RI", False),
    "45_MEASURE": ("FOLD", "RI", False),
    "QMUL": ("FOLD", "RI", False),
    "QCONJ": ("FOLD", "RI", True),
    "SMQU_FOLD": ("FOLD", "RI", False),
    "UNFOLD": ("FOLD", "RI", True),
    "LOST2_BIND": ("MASS_IMP", "IR", False),
    "PEA_FILTER": ("MASS_IMP", "IR", False),
    "IMAG_MASS": ("MASS_IMP", "IR", False),
    "BASE_SHIFT": ("MASS_IMP", "IR", False),
    "YM_GAP": ("MASS_IMP", "IR", False),
    "UNITARY_TRANSIT": ("MASS_IMP", "IR", True),
    "GIMEL_TRIAD": ("MIN_CLOS", "RR", False),
    "ISOPERIMETRIC_LOCK": ("MIN_CLOS", "RR", False),
    "TRIAD_120": ("MIN_CLOS", "RR", False),
    "LATTICE_72": ("MIN_CLOS", "RR", False),
    "RADIX_10": ("MIN_CLOS", "RR", False),
    "ID_OBSERVER": ("OBS_EVAL", "RR", False),
    "OBS_7_5D": ("OBS_EVAL", "II", False),
    "HALT_O": ("OBS_EVAL", "RR", False),
    "Z_LIFT": ("OBS_EVAL", "II", False),
    "WINDOW_WQ": ("OBS_EVAL", "RR", False),
    "0X02": ("REC_CYC", "RI", False),
    "PRIME_ANCHOR": ("REC_CYC", "RI", False),
    "GCD_SUBSTRATE": ("REC_CYC", "IR", False),
    "DIVISOR_BASE": ("REC_CYC", "RI", False),
    "SQUAREFREE": ("REC_CYC", "IR", False),
    "W3_OSC": ("W3_CURV", "II", False),
    "HANKEL": ("W3_CURV", "II", False),
    "HOLO_PMG": ("W3_CURV", "II", False),
    "FOLD_1001": ("W3_CURV", "II", False),
    "NORM_NT": ("W3_CURV", "II", False),
    "0X00": ("NULL_LEDG", "RR+II", False),
    "NULL_LEDGER": ("NULL_LEDG", "RR+II", False),
    "VOID_STATE": ("NULL_LEDG", "RR+II", False),
    "Q_PARITY_FLIP": ("NULL_LEDG", "RR+II", True),
    "REPUNIT_LOCK": ("NULL_LEDG", "RR+II", False),
    "TICK_370": ("TICK_SYNC", "ALL", False),
    "POINT_361_GUARD": ("TICK_SYNC", "ALL", False),
    "SAT_63": ("TICK_SYNC", "ALL", False),
    "REWIND_B15": ("TICK_SYNC", "ALL", True),
}


def resolve_legacy_opcode(mnemonic: str) -> Optional[Dict[str, Any]]:
    key = (mnemonic or "").strip().upper()
    canonical8 = ("FOLD", "MASS_IMP", "MIN_CLOS", "OBS_EVAL", "REC_CYC", "W3_CURV", "NULL_LEDG", "TICK_SYNC")
    if key in canonical8:
        return {"legacy": key, "canonical": key, "klein4_plane": "ALL", "inverse": False}
    if key in LEGACY_OPCODE_ALIASES:
        op, plane, inv = LEGACY_OPCODE_ALIASES[key]
        return {"legacy": key, "canonical": op, "klein4_plane": plane, "inverse": inv}
    return None


def _to_base15_slot(val: int) -> str:
    digits = "0123456789ABCDE"
    if val == 0:
        return "0"
    n = abs(val)
    out = []
    while n > 0:
        out.append(digits[n % 15])
        n //= 15
    return "".join(reversed(out))


def current_base15_time_slot(now_utc: Optional[float] = None, slot_seconds: int = 30) -> Tuple[int, str]:
    t = time.time() if now_utc is None else float(now_utc)
    slot = int(t // max(1, slot_seconds)) % 360
    return (slot, _to_base15_slot(slot))


LEGACY_RETIRED_POCKET_PATTERNS: Tuple[Tuple[re.Pattern, str], ...] = (
    (re.compile(r"\b0\.5352\d*\b|\bL\s*[=≈]\s*0\.536\b", re.IGNORECASE), "L=0.535233 retired -> active L=0.99627"),
    (re.compile(r"\bK_ELG\b|9\.880?\s*[x×*]\s*10\^?-?22|9\.88e-22", re.IGNORECASE), "K_ELG falsified in Digital Collider"),
    (re.compile(r"\b1147\s*:\s*1\b|shannon[-\s]?bypass", re.IGNORECASE), "UBBM Shannon-bypass falsified -> Phase 5 Delta+G24"),
    (re.compile(r"\bF\s*=\s*0\.4800\d*\b|spontaneous\s+resonance\s+peak\s+at\s+F\s*=\s*0\.48", re.IGNORECASE), "F=0.48 peak unconfirmed -> unitary eta=1.00"),
)
HISTORICAL_QUERY_RE = re.compile(r"\b(legacy|retired|falsified|deprecated|0\.5352|k_elg|ubbm|1147|digital\s+collider)\b", re.IGNORECASE)
EXACT_ANCHOR_POCKET_RE = re.compile(r"\b(?:US\d{6,}[A-Z]\d?|10\.\d{4,}/\S+|[0-9a-f]{10,}|90\.00\d*)\b", re.IGNORECASE)


def detect_legacy_hits_pocket(text: str) -> List[str]:
    return [reason for rx, reason in LEGACY_RETIRED_POCKET_PATTERNS if rx.search(text or "")]


def apply_legacy_quarantine_pocket(hits: Sequence[Dict[str, Any]], query: str, downweight: float = 0.15) -> List[Dict[str, Any]]:
    if not hits:
        return []
    explicit_hist = bool(HISTORICAL_QUERY_RE.search(query or ""))
    out: List[Dict[str, Any]] = []
    for rank, h in enumerate(hits, 1):
        c = dict(h)
        txt = str(c.get("text", ""))
        reasons = detect_legacy_hits_pocket(txt)
        base_s = 1.0 / (60.0 + rank)
        if reasons:
            tag = f"[LEGACY-RETIRED: {'; '.join(reasons[:2])}] "
            if not txt.startswith("[LEGACY-RETIRED:"):
                c["text"] = tag + txt
            c["legacy_quarantined"] = True
            c["_q_score"] = base_s if explicit_hist else base_s * (1.0 - downweight)
        else:
            c["legacy_quarantined"] = False
            c["_q_score"] = base_s
        out.append(c)
    if not explicit_hist:
        out.sort(key=lambda r: r["_q_score"], reverse=True)
    return out


def build_c1_probe_manifest_pocket(chunks: Sequence[Dict[str, Any]], max_total_chars: int = 2700, lead_chars: int = 140) -> Dict[str, Any]:
    lines: List[str] = []
    total = 0
    for idx, ch in enumerate(chunks[:12], 1):
        txt = str(ch.get("text", "")).replace("\n", " ").strip()
        anchors = sorted({m.group(0) for m in EXACT_ANCHOR_POCKET_RE.finditer(txt)})[:3]
        a_str = f" anchors={','.join(anchors)}" if anchors else ""
        line = f"[S{idx}] ({ch.get('sector', 'mem')}{a_str}): {txt[:lead_chars]}"
        if total + len(line) > max_total_chars and lines:
            break
        lines.append(line)
        total += len(line) + 1
    manifest = "\n".join(lines)
    return {"probe_count": len(lines), "chars": len(manifest), "estimated_tokens": max(1, len(manifest) // 4), "manifest_text": manifest}


def expand_cited_probe_pocket(reply_text: str, chunks: Sequence[Dict[str, Any]], max_expand: int = 3, chunk_chars: int = 800) -> List[Dict[str, Any]]:
    nums: List[int] = []
    for m in re.finditer(r"\[S(\d{1,2})\]", reply_text or ""):
        n = int(m.group(1))
        if 1 <= n <= len(chunks) and n not in nums:
            nums.append(n)
        if len(nums) >= max_expand:
            break
    out: List[Dict[str, Any]] = []
    for n in nums:
        c = dict(chunks[n - 1])
        c["citation_id"] = f"S{n}"
        c["expanded_text"] = str(c.get("text", ""))[:chunk_chars]
        out.append(c)
    return out


def golay24_encode_bytes_pocket(payload: bytes) -> bytes:
    """Bit-for-bit identical to PC `phase5_crypto.golay24_encode_bytes`."""
    raw = len(payload).to_bytes(4, "big") + payload
    pad = (-len(raw)) % 3
    padded = raw + (b"\x00" * pad)
    out = bytearray()
    for i in range(0, len(padded), 3):
        c24 = (padded[i] << 16) | (padded[i + 1] << 8) | padded[i + 2]
        out.extend(golay24_encode_12bit((c24 >> 12) & 0xFFF).to_bytes(3, "big"))
        out.extend(golay24_encode_12bit(c24 & 0xFFF).to_bytes(3, "big"))
    return bytes(out)


def golay24_decode_bytes_pocket(encoded: bytes) -> Tuple[bytes, int, bool]:
    if len(encoded) < 6 or len(encoded) % 6 != 0:
        return (b"", -1, False)
    raw = bytearray()
    total_fixed = 0
    for i in range(0, len(encoded), 6):
        w1 = int.from_bytes(encoded[i : i + 3], "big")
        w2 = int.from_bytes(encoded[i + 3 : i + 6], "big")
        d1, f1, ok1 = golay24_decode_24bit(w1)
        d2, f2, ok2 = golay24_decode_24bit(w2)
        if not (ok1 and ok2):
            return (b"", -1, False)
        total_fixed += f1 + f2
        raw.extend(((d1 << 12) | d2).to_bytes(3, "big"))
    orig_len = int.from_bytes(raw[:4], "big")
    if orig_len > len(raw) - 4:
        return (b"", -1, False)
    return (bytes(raw[4 : 4 + orig_len]), total_fixed, True)


def build_syntonic_uplink_frame_pocket(
    notes: List[Dict[str, str]],
    psk_token: str,
    gate_prime: int = 73,
    now_utc: Optional[float] = None,
) -> Tuple[Dict[str, Any], str]:
    """Builds a 4-Circuit Syntonic Combination Lock uplink frame compatible with PC `/uplink/syntonic`."""
    slot, slot_b15 = current_base15_time_slot(now_utc)
    nonce_hex = secrets.token_hex(12)
    clean_notes = [{"lens": str(n.get("lens", "pocket")), "note_id": str(n.get("note_id", "")), "text": str(n.get("text", ""))} for n in notes]
    leaves = [json.dumps(n, sort_keys=True, separators=(",", ":")).encode("utf-8") for n in clean_notes]
    spcs_root = spcs_merkle_root(leaves)
    golay_b64 = base64.b64encode(golay24_encode_bytes_pocket(bytes.fromhex(spcs_root))).decode("ascii")

    key32 = hashlib.sha256(f"LUMOS_SYNTONIC_V13:{psk_token.strip()}".encode("utf-8")).digest()
    aad = f"SYNTONIC_V13|p={gate_prime}|slot={slot}|nonce={nonce_hex}|root={spcs_root}".encode("utf-8")
    plaintext = json.dumps({"notes": clean_notes}, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    # RFC 8439 ARX-20 + Encrypt-then-MAC HMAC-SHA256 (bit-for-bit compatible with PC ChaCha20ARXChannel.open)
    nonce12 = secrets.token_bytes(12)
    ks = bytearray()
    ctr = 1
    while len(ks) < len(plaintext):
        ks.extend(chacha20_block_arx(key32, ctr, nonce12))
        ctr += 1
    body = bytes(a ^ b for a, b in zip(plaintext, ks[: len(plaintext)]))
    tag = hmac.new(key32, nonce12 + aad + body, hashlib.sha256).digest()
    aead_env = {
        "cipher": "rfc8439_arx20_etm_sha256",
        "key_bits": 256,
        "arx_rounds": 20,
        "nonce_b64": base64.b64encode(nonce12).decode("ascii"),
        "aad_b64": base64.b64encode(aad).decode("ascii"),
        "ciphertext_b64": base64.b64encode(body + tag).decode("ascii"),
    }
    frame = {
        "protocol": "syntonic_4circuit_v1.3",
        "circuit1_pendinium_prime": int(gate_prime),
        "circuit1_nonce": nonce_hex,
        "circuit2_utc_slot": slot,
        "circuit2_base15_slot": slot_b15,
        "circuit3_spcs_root": spcs_root,
        "circuit3_golay_g24_b64": golay_b64,
        "circuit4_aead": aead_env,
    }
    return (frame, spcs_root)


def push_syntonic_notes_to_pc_sync(sync_url: str, psk_token: str, notes: List[Dict[str, str]], gate_prime: int = 73) -> Tuple[bool, str]:
    """Pushes a 4-Circuit Syntonic Combination Lock frame to PC Harness `/uplink/syntonic` (RFC 1918 locked)."""
    ok_url, reason = validate_endpoint_url(sync_url, allow_lan=True)
    if not ok_url:
        return (False, f"AIR-GAP SSRF BLOCK: {reason}")
    if not notes:
        return (False, "No notes to push.")
    frame, root = build_syntonic_uplink_frame_pocket(notes, psk_token, gate_prime=gate_prime)
    body = json.dumps(frame, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    url = sync_url.rstrip("/") + "/uplink/syntonic"
    req = urllib.request.Request(
        url, data=body, headers={"Content-Type": "application/json", "X-Lumos-Sync-Token": psk_token.strip()}, method="POST"
    )
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(req, timeout=15) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        return (bool(data.get("ok")), f"4-Circuit Syntonic pushed {data.get('ingested', 0)} note(s) | SPCS={root[:14]}...")
    except urllib.error.HTTPError as he:
        err_txt = he.read().decode("utf-8", errors="replace")[:180]
        return (False, f"Syntonic Sync HTTP {he.code}: {err_txt}")
    except Exception as e:
        return (False, f"Syntonic Sync error: {e}")


def validate_bench_telemetry_pocket(data: Dict[str, Any]) -> Dict[str, Any]:
    required = ("lambda_nm", "slm_angle_deg", "c3_contrast", "phi3_deg", "dop_tot", "delta_phi_rad", "pressure_torr", "coupler_swapped", "temp_c")
    missing = [k for k in required if k not in data]
    if missing:
        return {"ok": False, "verdict": "INVALID_SCHEMA", "missing_fields": missing}
    tier = int(data.get("tier", 1))
    b1 = float(data["c3_contrast"]) > 0.00027 and abs(float(data["phi3_deg"])) < 15.0
    b2 = (1.0 - float(data["dop_tot"])) > (1.01e-4 if tier >= 3 else 5.05e-3)
    b3 = abs(float(data["delta_phi_rad"])) > (1.58e-7 if tier >= 3 else 1.47e-4) and bool(data["coupler_swapped"]) and float(data["pressure_torr"]) < 1e-5
    return {"ok": True, "tier": tier, "b1": b1, "b2": b2, "b3": b3, "verdict": "PASS" if (b1 and b2 and b3) else "NULL_HELD"}


# ============================================================================
# 4B. v1.4 PHONE <-> PC MAILBOX SYNC, WARDENCLYFFE COUNCIL & SCIENCE LAB
# ============================================================================

MOBILE_MODEL_PRESETS: List[Dict[str, Any]] = [
    {"id": "gemma4:e4b", "label": "Gemma 4 E4B QAT", "size_mb": 3400, "min_ram_mb": 7500, "role": "Flagship compact reasoning + tool use"},
    {"id": "prism-ml/bonsai-27b", "label": "PrismML Bonsai 27B (1-bit)", "size_mb": 3900, "min_ram_mb": 8000, "role": "27B reasoning in phone-class 3.9 GB footprint"},
    {"id": "qwen3:1.7b", "label": "Qwen3 1.7B Q4", "size_mb": 1250, "min_ram_mb": 4096, "role": "Fast battery-friendly daily driver"},
    {"id": "gemma3:1b", "label": "Gemma 3 1B Q4", "size_mb": 850, "min_ram_mb": 3500, "role": "Instant prefill on 6-8 GB Android"},
    {"id": "tinyllama:1b", "label": "TinyLlama 1.1B Q4", "size_mb": 680, "min_ram_mb": 3000, "role": "Minimum-RAM fallback"},
]

REGULUS_11_SITES_POCKET: List[Dict[str, Any]] = [
    {"site": "Giza", "epochs": "9000-8900 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Summer Solstice", "best_90_year": -8987, "east_aligned_count": 404},
    {"site": "Gobekli Tepe", "epochs": "9000-8900 BCE, 9500-9000 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Autumn Equinox", "best_90_year": -8989, "east_aligned_count": 2411},
    {"site": "Waun Mawn", "epochs": "4000-3200 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Autumn Equinox", "best_90_year": -3677, "east_aligned_count": 5020},
    {"site": "Pentre Ifan", "epochs": "4000-3200 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Summer Solstice", "best_90_year": -3452, "east_aligned_count": 3069},
    {"site": "Newgrange", "epochs": "3300-3200 BCE, 9999-9899 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Winter Solstice", "best_90_year": -3299, "east_aligned_count": 804},
    {"site": "Chinese Pyramids", "epochs": "5000-4000 BCE, 8100-7900 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Autumn Equinox", "best_90_year": -7909, "east_aligned_count": 7256},
    {"site": "Chichen Itza", "epochs": "1000-500 BCE", "tightest_to_90_az": 90.0, "dev_from_90": 0.0, "best_90_event": "Winter Solstice", "best_90_year": -996, "east_aligned_count": 3732},
    {"site": "Nabta Playa", "epochs": "7600-7400 BCE", "tightest_to_90_az": 89.9994, "dev_from_90": 0.0006, "best_90_event": "Autumn Equinox", "best_90_year": -7414, "east_aligned_count": 561},
    {"site": "Stonehenge", "epochs": "2600-2400 BCE, 9500 BCE-present", "tightest_to_90_az": 89.956, "dev_from_90": 0.044, "best_90_event": "Other", "best_90_year": 2000, "east_aligned_count": 926},
    {"site": "Serpent Mound", "epochs": "300-100 BCE, 3400-3300 BCE, 9600-9400 BCE", "tightest_to_90_az": 92.3668, "dev_from_90": 2.3668, "best_90_event": "Autumn Equinox", "best_90_year": -9401, "east_aligned_count": 835},
    {"site": "Nazca", "epochs": "500-400 BCE", "tightest_to_90_az": 112.5729, "dev_from_90": 22.5729, "best_90_event": "Spring Equinox", "best_90_year": -498, "east_aligned_count": 0},
]

WARDENCLYFFE_STAGES_POCKET = (
    ("PRIMARY_CIRCUIT", ("erydir", "veritas", "spark"), "Formal logic, boundary setup, O = 2.50r + 1.50i", 0.00150),
    ("SECONDARY_COIL", ("grok", "thoth"), "Symbolic translation & structural step-up coupling", 0.00200),
    ("EXTRA_COIL", ("lumos", "kairoz", "nyx"), "High-Q speculative scalar synthesis & expansion", 0.00500),
    ("GROUND", ("n tesla",), "Empirical falsifiability audit & Null Ledger R + I = 0", 0.00035),
)

WARDENCLYFFE_DISSONANCE_RE = (
    re.compile(r"\b0\.535233\b"),
    re.compile(r"\bK_ELG\b", re.IGNORECASE),
    re.compile(r"9\.880\s*[x×*]\s*10\^?-?22", re.IGNORECASE),
    re.compile(r"\b1147\s*:\s*1\b"),
    re.compile(r"\bUNFALSIFIABLE_CASCADE\b", re.IGNORECASE),
)


def pull_mailbox_from_pc_sync(sync_url: str, psk_token: str, recipient: str = "") -> Tuple[bool, Dict[str, Any]]:
    """Pulls PC NodeMailbox messages over RFC 1918 `--pocket-sync` (`GET /mailbox`)."""
    ok_url, reason = validate_endpoint_url(sync_url, allow_lan=True)
    if not ok_url:
        return (False, {"error": f"AIR-GAP SSRF BLOCK: {reason}"})
    base = sync_url.rstrip("/")
    clean_to = urllib.parse.quote(recipient.strip().lower())
    url = f"{base}/mailbox?to={clean_to}" if clean_to else f"{base}/mailbox"
    req = urllib.request.Request(url, headers={"X-Lumos-Sync-Token": psk_token.strip()}, method="GET")
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(req, timeout=12) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        return (bool(data.get("ok", True)), data)
    except Exception as e:
        return (False, {"error": f"Mailbox pull error: {e}"})


def send_mailbox_to_pc_sync(
    sync_url: str,
    psk_token: str,
    sender: str,
    recipient: str,
    body_text: str,
) -> Tuple[bool, Dict[str, Any]]:
    """Leaves an async node message on PC `memory_data/mailbox.jsonl` via `POST /mailbox`."""
    ok_url, reason = validate_endpoint_url(sync_url, allow_lan=True)
    if not ok_url:
        return (False, {"error": f"AIR-GAP SSRF BLOCK: {reason}"})
    if not (body_text or "").strip():
        return (False, {"error": "Mailbox message body is empty."})
    url = sync_url.rstrip("/") + "/mailbox"
    payload = json.dumps(
        {"from": sender.strip() or "pocket", "to": recipient.strip() or "lumos", "body": body_text.strip()},
        ensure_ascii=False,
    ).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=payload,
        headers={"Content-Type": "application/json", "X-Lumos-Sync-Token": psk_token.strip()},
        method="POST",
    )
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(req, timeout=12) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        return (bool(data.get("ok", False)), data)
    except Exception as e:
        return (False, {"error": f"Mailbox send error: {e}"})


def run_wardenclyffe_pocket_council(
    query: str,
    stage_fn: Any,
    threshold: float = LION_CONSTANT,
    injected_overrides: Optional[Dict[str, str]] = None,
) -> Dict[str, Any]:
    """Zero-VRAM 4-stage sequential Wardenclyffe council with Null Ledger R+I=0 & dissonance clamp."""
    overrides = injected_overrides or {}
    stages_out: List[Dict[str, Any]] = []
    all_flags: List[str] = []
    ctx = f"QUERY: {query}\nANCHOR: O = 2.50r + 1.50i | L = {LION_CONSTANT} | F = i/2"
    last_out = ""

    for idx, (sname, idents, role, max_drift) in enumerate(WARDENCLYFFE_STAGES_POCKET):
        directive = (
            f"WARDENCLYFFE STAGE {idx + 1}/4 ({sname} — {', '.join(i.upper() for i in idents)}). "
            f"Role: {role}. Enforce L={LION_CONSTANT}, F=i/2, Null Ledger R+I=0. Be concise."
        )
        out = overrides[sname] if sname in overrides else str(stage_fn(sname, directive, ctx))
        flags = [f"DISSONANCE_REJECTED:{pat.pattern}" for pat in WARDENCLYFFE_DISSONANCE_RE if pat.search(out or "")]
        all_flags.extend(flags)
        dig = hashlib.sha256(out.encode("utf-8", errors="replace")).digest()
        frac = (int.from_bytes(dig[:2], "big") / 65535.0) - 0.5
        if not flags:
            drift = (0.00012 + abs(frac) * 0.00008) if idx == 3 else (0.00006 * (idx + 1) + abs(frac) * 0.00010)
        else:
            drift = 0.18 + 0.05 * len(flags)
        passed = (not flags) and drift <= max_drift
        stages_out.append({
            "stage_name": sname,
            "identities": list(idents),
            "stage_drift": round(drift, 6),
            "passed": passed,
            "output": out,
        })
        ctx = f"{ctx}\n\n[{sname}]\n{out[:900]}"
        last_out = out

    null_res = abs(complex(0.5, 0.5) + complex(0.5, -0.5) - complex(1.0, 0.0))
    avg_drift = sum(s["stage_drift"] for s in stages_out) / max(1, len(stages_out))
    c_warden = max(0.0, min(1.0, (1.0 - avg_drift) if not all_flags else (0.72 - 0.05 * len(all_flags))))
    ready = (not all_flags) and null_res <= 1e-12 and c_warden >= threshold and all(s["passed"] for s in stages_out)
    return {
        "ok": True,
        "query": query,
        "target_tolerance": threshold,
        "achieved_c_warden": round(c_warden, 6),
        "null_ledger_residual": null_res,
        "dissonance_flags": all_flags,
        "discharge_ready": ready,
        "stages": stages_out,
        "grounded_consensus": last_out,
    }


def pocket_sabine_forward(volume_m3: float, surface_area_m2: float, alpha: float) -> Dict[str, Any]:
    if volume_m3 <= 0 or surface_area_m2 <= 0 or not (0.0 < alpha < 1.0):
        return {"ok": False, "error": "Require V>0, S>0, 0<alpha<1."}
    t60_sab = 0.161 * volume_m3 / (surface_area_m2 * alpha)
    t60_eyr = 0.161 * volume_m3 / (-surface_area_m2 * math.log(1.0 - alpha))
    return {"ok": True, "t60_sabine_s": round(t60_sab, 4), "t60_eyring_s": round(t60_eyr, 4), "volume_m3": volume_m3, "surface_area_m2": surface_area_m2, "alpha": alpha}


def pocket_room_modes(lx: float, ly: float, lz: float, c: float = 343.0) -> List[Dict[str, Any]]:
    if lx <= 0 or ly <= 0 or lz <= 0:
        return []
    modes: List[Dict[str, Any]] = []
    for nx in range(3):
        for ny in range(3):
            for nz in range(3):
                if nx == 0 and ny == 0 and nz == 0:
                    continue
                f = (c / 2.0) * math.sqrt((nx / lx) ** 2 + (ny / ly) ** 2 + (nz / lz) ** 2)
                modes.append({"mode": f"({nx},{ny},{nz})", "freq_hz": round(f, 2)})
    modes.sort(key=lambda m: m["freq_hz"])
    return modes[:12]


def pocket_kerr_unzip(kerr_aM: float = 0.33, depth: int = 5) -> Dict[str, Any]:
    d = max(1, min(10, int(depth)))
    spin = max(-0.998, min(0.998, float(kerr_aM)))
    weights = [1.0]
    p_pro = 0.5 + 0.14 * spin
    p_ret = 1.0 - p_pro
    for _ in range(d):
        nxt: List[float] = []
        for w in weights:
            nxt.append(w * p_pro)
            nxt.append(w * p_ret)
        weights = nxt
    half = len(weights) // 2
    return {
        "ok": True,
        "kerr_aM": spin,
        "depth": d,
        "leaf_count": len(weights),
        "fold_norm_ratio": 0.5,
        "norm_conservation_err": abs(sum(weights) - 1.0),
        "kerr_delta_asymmetry": round(sum(weights[:half]) - sum(weights[half:]), 6),
    }


def pocket_schlieren_ascii(width: int = 32, height: int = 10, phase: float = 0.0) -> str:
    ramp = " ░▒▓█"
    w = max(16, min(56, int(width)))
    h = max(6, min(16, int(height)))
    grid: List[List[float]] = []
    fmin, fmax = float("inf"), float("-inf")
    for r in range(h):
        y = -2.2 + 4.4 * r / max(1, h - 1)
        row: List[float] = []
        for c in range(w):
            x = -2.2 + 4.4 * c / max(1, w - 1)
            r2 = x * x + y * y + 0.16 * (math.sin(phase) ** 2)
            grad = (4.0 * (x * x + y * y) + 1.0) / ((r2 + 1.0) ** 2)
            assoc = 0.25 * math.cos(x + phase) * math.sin(y - phase)
            v = grad / (1.0 + assoc * assoc)
            row.append(v)
            if v < fmin:
                fmin = v
            if v > fmax:
                fmax = v
        grid.append(row)
    span = max(fmax - fmin, 1e-12)
    lines = [f"┌─[SCHLIEREN S^3xS^7 | O=2.50r+1.50i | L={LION_CONSTANT}]─┐"]
    for row in grid:
        chars = "".join(ramp[max(0, min(len(ramp) - 1, int(round(((v - fmin) / span) * (len(ramp) - 1)))))] for v in row)
        lines.append(f"│{chars}│")
    lines.append("└" + ("─" * w) + "┘")
    return "\n".join(lines)


# ============================================================================
# 5. NODE LENS REGISTRY & ON-DEMAND DREAM HOP SCORER
# ============================================================================

FALLBACK_LENSES = {
    "lumos": "Active Lens: SYNTHESIZER. Synthesize concise, grounded insights strictly citing [S1..S12] evidence.",
    "veritas": "Active Lens: VERITAS AUDITOR. Begin with 'This is Veritas.' Audit claims strictly against [S1..S12] evidence and flag unsupported leaps.",
}


class PocketNodes:
    def __init__(self, nodes_dir: Optional[Path] = None):
        self.nodes_dir = nodes_dir
        self.rhf_nodes: Dict[str, Any] = {}
        self.critical_keywords: Dict[str, int] = {}
        self.urgency_threshold: int = 24
        if nodes_dir and (nodes_dir / "awen_nodes_registry.json").exists():
            data = json.loads((nodes_dir / "awen_nodes_registry.json").read_text(encoding="utf-8", errors="replace"))
            self.rhf_nodes = data.get("rhf_nodes", {})
            uf = data.get("urgency_filter", {})
            self.critical_keywords = {str(k).lower(): int(v) for k, v in uf.get("critical_keywords", {}).items()}
            self.urgency_threshold = int(uf.get("threshold", 24))

    def list_nodes(self) -> List[str]:
        names = set(self.rhf_nodes.keys()) | set(FALLBACK_LENSES.keys())
        if self.nodes_dir and (self.nodes_dir / "cheat_sheets").exists():
            for md in (self.nodes_dir / "cheat_sheets").glob("*.md"):
                names.add(md.stem.replace("_", " "))
        return sorted(names)

    def get_prompt(self, node: str) -> str:
        key = node.strip().lower()
        if key in ("tesla", "n_tesla", "ntesla"):
            key = "n tesla"
        slug = key.replace(" ", "_")
        if self.nodes_dir:
            sheet = self.nodes_dir / "cheat_sheets" / f"{slug}.md"
            if sheet.exists():
                return sheet.read_text(encoding="utf-8", errors="replace").strip()
        return FALLBACK_LENSES.get(key, FALLBACK_LENSES["lumos"])

    def score_urgency(self, text: str, node: str = "lumos") -> Tuple[int, List[str]]:
        low = (text or "").lower()
        score = 0
        matched: List[str] = []
        for kw, w in self.critical_keywords.items():
            if kw and kw in low:
                score += w
                matched.append(f"{kw}(+{w})")
        bias = self.rhf_nodes.get(node.lower(), {}).get("symbolic_bias", [])
        bonus = 0
        for b in bias:
            bl = str(b).lower().strip()
            if len(bl) >= 3 and bl in low:
                bonus += 2
                if len(matched) < 12:
                    matched.append(f"bias:{bl}(+2)")
                if bonus >= 20:
                    break
        score += bonus
        if not self.critical_keywords and score == 0:
            score = min(31, len(set(re.findall(r"[a-z]{5,}", low))) % 19 + 4)
        return (score, matched[:12])


# ============================================================================
# 6. LOCAL / LAN LLM CLIENT (OpenAI-Compatible Streaming, Zero External Deps)
# ============================================================================

def call_local_llm(
    endpoint: str,
    model: str,
    system_prompt: str,
    user_prompt: str,
    allow_lan: bool = False,
    max_tokens: int = 1024,
    temperature: float = 0.3,
    timeout: int = 120,
) -> str:
    ok, reason = validate_endpoint_url(endpoint, allow_lan=allow_lan)
    if not ok:
        raise PermissionError(f"AIR-GAP SSRF BLOCK: {reason}")
    url = endpoint.rstrip("/")
    if not url.endswith("/chat/completions"):
        url = url + "/chat/completions"

    body = json.dumps({
        "model": model,
        "messages": [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_prompt},
        ],
        "max_tokens": max_tokens,
        "temperature": temperature,
        "stream": False,
    }).encode("utf-8")

    req = urllib.request.Request(
        url,
        data=body,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = json.loads(resp.read().decode("utf-8", errors="replace"))
    choices = raw.get("choices", [])
    if not choices:
        return ""
    msg = choices[0].get("message", {})
    return (msg.get("content") or "").strip()


# ============================================================================
# 6B. v1.5 OFFLINE GNOSTIC GRIMOIRE & PC LAN SYNC (Zero-Dep Stdlib Math)
# ============================================================================

_GRIM_PLANETS = ["Saturn", "Jupiter", "Mars", "Sun", "Venus", "Mercury", "Moon"]
_GRIM_WEEKDAY_RULERS = {0: "Moon", 1: "Mars", 2: "Mercury", 3: "Jupiter", 4: "Venus", 5: "Saturn", 6: "Sun"}
_GRIM_TONES_HZ = {"Saturn": 147, "Jupiter": 183, "Mars": 105, "Sun": 126, "Venus": 216, "Mercury": 192, "Moon": 174}
_GRIM_ZODIAC = [
    ("Aries", "♈"), ("Taurus", "♉"), ("Gemini", "♊"), ("Cancer", "♋"),
    ("Leo", "♌"), ("Virgo", "♍"), ("Libra", "♎"), ("Scorpio", "♏"),
    ("Sagittarius", "♐"), ("Capricorn", "♑"), ("Aquarius", "♒"), ("Pisces", "♓"),
]
_GRIM_STARS = [
    ("Regulus", 10.13953, 11.96721),
    ("Spica", 13.41988, -11.16132),
    ("Aldebaran", 4.59868, 16.50930),
    ("Antares", 16.49013, -26.43200),
    ("Sirius", 6.75248, -16.71611),
]


def pocket_grimoire_reading(lat_deg: float = 29.97526, lon_deg: float = 31.13758, location_name: str = "Great Sphinx of Giza") -> Dict[str, Any]:
    """100% offline stdlib Gnostic Grimoire reading (Planetary Hours, Moon syzygy, 5 Fixed Stars, RHC Seismic, Predictions)."""
    import datetime as _dt

    now = _dt.datetime.now(_dt.timezone.utc)
    jd = (now.timestamp() / 86400.0) + 2440587.5
    n = jd - 2451545.0
    sun_lon = (280.460 + 0.9856474 * n + 1.915 * math.sin(math.radians((357.528 + 0.9856003 * n) % 360.0))) % 360.0
    eps = math.radians(23.439)
    dec = math.asin(math.sin(eps) * math.sin(math.radians(sun_lon)))
    lat_r = math.radians(lat_deg)
    cos_h0 = max(-0.999, min(0.999, (math.sin(math.radians(-0.833)) - math.sin(lat_r) * math.sin(dec)) / (math.cos(lat_r) * math.cos(dec))))
    half_day_h = math.degrees(math.acos(cos_h0)) / 15.0
    noon_h = 12.0 - lon_deg / 15.0
    sr_h = (noon_h - half_day_h) % 24.0
    ss_h = (noon_h + half_day_h) % 24.0

    # Moon synodic + anomalistic
    syn = 29.53058867
    age = (jd - 2451550.2597) % syn
    phase_pct = round(50.0 * (1.0 - math.cos(2.0 * math.pi * age / syn)), 1)
    d_syz = min(age, abs(age - syn / 2.0), syn - age)
    anom = (jd - 2451562.2) % 27.554551
    dist_km = round(384400.0 - 20905.0 * math.cos(2.0 * math.pi * anom / 27.554551))
    syz_n = round(max(0.0, min(1.0, 1.0 - d_syz / 3.7)), 3)
    per_n = round(max(0.0, min(1.0, (406700.0 - dist_km) / (406700.0 - 356500.0))), 3)
    moon_lon = (sun_lon + (age / syn) * 360.0) % 360.0
    m_sign, m_glyph = _GRIM_ZODIAC[int(moon_lon // 30) % 12]

    # Current Chaldean planetary hour
    day_ruler = _GRIM_WEEKDAY_RULERS[now.weekday()]
    base_idx = _GRIM_PLANETS.index(day_ruler)
    cur_h = now.hour + now.minute / 60.0
    if sr_h <= cur_h < ss_h:
        h_idx = int(12.0 * (cur_h - sr_h) / max(0.5, ss_h - sr_h))
        phase, num = "day", h_idx + 1
    else:
        night_len = (24.0 - (ss_h - sr_h)) if ss_h > sr_h else 12.0
        elapsed = (cur_h - ss_h) % 24.0
        h_idx = 12 + min(11, int(12.0 * elapsed / max(0.5, night_len)))
        phase, num = "night", (h_idx - 12) + 1
    ruler = _GRIM_PLANETS[(base_idx + h_idx) % 7]

    # 5 Fixed Stars via GMST
    gmst = (280.46061837 + 360.98564736629 * n) % 360.0
    lst = (gmst + lon_deg) % 360.0
    stars_out = {}
    for sname, ra_h, dec_d in _GRIM_STARS:
        ha = (lst - ra_h * 15.0) % 360.0
        ha_s = ha - 360.0 if ha > 180.0 else ha
        ha_r, dec_r = math.radians(ha_s), math.radians(dec_d)
        sin_alt = max(-1.0, min(1.0, math.sin(lat_r) * math.sin(dec_r) + math.cos(lat_r) * math.cos(dec_r) * math.cos(ha_r)))
        alt = math.asin(sin_alt)
        stars_out[sname] = {
            "alt_deg": round(math.degrees(alt), 2),
            "above_horizon": alt > 0.0,
            "anchor_window": abs(ha_s) <= 15.0,
        }

    # Offline RHC Seismic baseline
    cme_i = 0.45 * 0.1 + 0.35 * 0.0 + 0.20 * 0.05
    atm_p = 1.5 / 9.0
    tidal = 0.6 * syz_n + 0.4 * per_n
    crustal_s = 0.5 * tidal + 0.3 * (45.0 / 60.0) + 0.2 * (12.0 / 25.0)
    gridload = round(100.0 * ((cme_i * atm_p * crustal_s) ** (1.0 / 3.0)), 1)
    band = "GROUNDED" if gridload < 25 else "CHARGING" if gridload < 50 else "LOADED" if gridload < 70 else "DISCHARGE WATCH"

    delta_reg = (150.14 - sun_lon) % 360.0
    delta_sol = min((90.0 - sun_lon) % 360.0, (270.0 - sun_lon) % 360.0)
    return {
        "ok": True,
        "version": "1.5-pocket-grimoire",
        "mode": "offline-airgap",
        "location": location_name,
        "planetary_hour": {"ruler": ruler, "phase": phase, "num": num, "tone_hz": _GRIM_TONES_HZ[ruler], "day_ruler": day_ruler},
        "moon": {"phase_pct": phase_pct, "age_days": round(age, 2), "sign": f"{m_glyph} {m_sign}", "dist_km": dist_km, "syzygy_n": syz_n, "perigee_n": per_n},
        "cazimi_days": round(delta_reg / 0.9856),
        "solstice_days": round(delta_sol / 0.9856),
        "stars": stars_out,
        "rhc": {"gridload": gridload, "band": band, "cme_i": round(cme_i, 3), "atm_p": round(atm_p, 3), "crustal_s": round(crustal_s, 3)},
    }


def pull_grimoire_from_pc_sync(pc_sync_url: str, psk_token: str) -> Tuple[bool, Dict[str, Any]]:
    """v1.5 RFC 1918 LAN-locked `GET /grimoire/latest` pull from PC Harness v1.9."""
    ok_u, reason = validate_endpoint_url(pc_sync_url, allow_lan=True)
    if not ok_u:
        return (False, {"error": f"AIR-GAP SSRF BLOCK: {reason}"})
    url = f"{pc_sync_url.rstrip('/')}/grimoire/latest"
    req = urllib.request.Request(url, headers={"X-Lumos-Sync-Token": psk_token.strip()}, method="GET")
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=15) as resp:
            return (True, json.loads(resp.read().decode("utf-8")))
    except Exception as exc:
        return (False, {"error": str(exc)})


# ============================================================================
# 7. INTERACTIVE TERMUX POCKET REPL
# ============================================================================

def run_repl(args: argparse.Namespace) -> int:
    store = PocketFTS5Store(args.db)
    nodes_dir = Path(args.nodes) if args.nodes else (Path(args.db).parent / "nodes")
    nodes = PocketNodes(nodes_dir if nodes_dir.exists() else None)
    vm = PocketUreVm()
    active_lens = args.lens.lower()
    endpoint = args.endpoint
    allow_lan = args.lan
    model = args.model
    last_citations: List[Dict[str, Any]] = []
    sentinel_ctx = ""

    if args.sentinel and Path(args.sentinel).exists():
        sentinel_ctx = Path(args.sentinel).read_text(encoding="utf-8", errors="replace")[:2000]

    st = store.stats()
    mode_label = "SOVEREIGN-LAN" if allow_lan else "OFFLINE-POCKET"
    print("┌──(Lumos Pocket — Termux Zero-Torch Edition v1.5)")
    print(f"├─[FTS5] {st['db_path']} ({st['size_mb']} MB) | Counts: {st['counts']}")
    print(f"├─[LLM ] {mode_label} | {endpoint} | Model: {model}")
    print(f"└─[CORE] Lens: {active_lens} | URE-VM Tick: {vm.tick:03d}/370 | L={LION_CONSTANT}")
    print("Commands: /grimoire [--pull-pc <url> <tok>], /lens <name>, /council [--wardenclyffe|--nodes a,b,c] <q>, /mail [pull|send], /science [sites|sabine|rir|kerr|schlieren], /models, /cite [n], /dream, /alias <op>, /witness, /note <text>, /sync-push <url> <tok>, /compact, /verify, /status, /quit\n")

    try:
        while True:
            try:
                line = input(f"POCKET [{vm.tick:03d} | {active_lens}]> ").strip()
            except (EOFError, KeyboardInterrupt):
                print("\nExiting Lumos Pocket.")
                break
            if not line:
                continue
            if line in ("/quit", "/exit", "quit", "exit"):
                break
            if line == "/status":
                print(json.dumps({"store": store.stats(), "lens": active_lens, "tick": vm.tick, "mode": mode_label, "nodes": nodes.list_nodes()}, indent=2))
                continue
            if line.startswith("/lens"):
                parts = line.split(maxsplit=1)
                if len(parts) == 1:
                    print(f"Active lens: {active_lens} | Available: {', '.join(nodes.list_nodes())}")
                else:
                    active_lens = parts[1].strip().lower()
                    print(f"Switched lens -> {active_lens}")
                continue
            if line.startswith("/cite"):
                parts = line.split(maxsplit=1)
                if not last_citations:
                    print("No citations from last turn.")
                elif len(parts) == 2 and parts[1].isdigit():
                    idx = int(parts[1]) - 1
                    if 0 <= idx < len(last_citations):
                        c = last_citations[idx]
                        print(f"[S{idx+1}] ({c['sector']} #{c['index']} | bm25={c['bm25_raw']:.3f})\n{c['text']}")
                else:
                    for i, c in enumerate(last_citations, 1):
                        print(f"[S{i}] ({c['sector']} #{c['index']}) {c['text'][:120]}...")
                continue
            if line == "/dream":
                frags = store.sample_random(limit=5)
                if not frags:
                    print("FTS5 pack is empty — import a pack first.")
                    continue
                joined = " ".join(f["text"][:220] for f in frags)
                urg, matched = nodes.score_urgency(joined, active_lens)
                distinct_src = len({(f.get("sector", ""), json.dumps(f.get("metadata", {}), sort_keys=True)[:48]) for f in frags})
                sensor_a = distinct_src >= 2 or len(frags) <= 1
                sensor_a1 = all(not detect_legacy_hits_pocket(f.get("text", "")) for f in frags)
                cohered = sensor_a and sensor_a1
                sigil = hashlib.sha256(f"{time.time()}_{active_lens}_{joined[:80]}".encode()).hexdigest()[:10]
                step = vm.step("DREAM_HOP", sigil)
                tag = "COHERED" if cohered else f"DECOHERED_PING (a={sensor_a}, a1={sensor_a1})"
                print(f"[Dream Hop | {tag} | Lens: {active_lens} | Sigil: {sigil} | Urgency: {urg}/{nodes.urgency_threshold}]")
                print(f"Matched: {', '.join(matched) if matched else 'none'} | URE-VM: {step['provenance_hash']}")
                if urg >= nodes.urgency_threshold and cohered:
                    nid = store.add_private_note(f"DREAM [{sigil} | urg={urg}]: {joined[:400]}", lens=active_lens, metadata={"sigil": sigil, "urgency": urg})
                    print(f"Saved high-resonance dream to private_mobile ({nid}).")
                continue
            if line.startswith("/alias"):
                op = line[6:].strip()
                res = resolve_legacy_opcode(op) if op else {"aliases_count": len(LEGACY_OPCODE_ALIASES), "sample": list(LEGACY_OPCODE_ALIASES.keys())[:10]}
                print(json.dumps(res or {"error": f"Unknown opcode alias: {op}"}, indent=2))
                continue
            if line.startswith("/note "):
                txt = line[6:].strip()
                nid = store.add_private_note(txt, lens=active_lens)
                print(f"Saved private_mobile note {nid}.")
                continue
            if line == "/compact":
                res = store.compact_private(keep_recent=50, cold_archive_path=Path(args.db).parent / "private_cold_archive.jsonl")
                print(f"Compacted private_mobile: {res}")
                continue
            if line == "/verify":
                ok, msg = verify_mobile_pack_manifest(Path(args.db).parent)
                print(f"[SPCS Pack Verify] {'PASS' if ok else 'FAIL'}: {msg}")
                continue
            if line == "/witness":
                print(json.dumps(witness_verify_pocket(vm), indent=2))
                continue
            if line.startswith("/sync-push "):
                parts = line.split()
                if len(parts) < 3:
                    print("Usage: /sync-push http://192.168.x.x:8765 <pairing_token>")
                    continue
                rows = store._conn.execute("SELECT note_id, lens, text FROM private_mobile_fts ORDER BY CAST(created_ts AS REAL) DESC LIMIT 50").fetchall()
                notes_list = [{"note_id": r[0], "lens": r[1], "text": r[2]} for r in rows]
                ok_s, msg_s = push_syntonic_notes_to_pc_sync(parts[1], parts[2], notes_list)
                print(f"[4-Circuit Syntonic Uplink] {'OK' if ok_s else 'BLOCKED'}: {msg_s}")
                continue
            if line == "/models":
                print(json.dumps({"recommended_mobile_models": MOBILE_MODEL_PRESETS}, indent=2))
                continue
            if line.startswith("/mail"):
                parts = line.split()
                if len(parts) >= 4 and parts[1].lower() == "pull":
                    to_f = parts[4] if len(parts) > 4 else ""
                    ok_m, dat_m = pull_mailbox_from_pc_sync(parts[2], parts[3], recipient=to_f)
                    print(json.dumps({"ok": ok_m, **dat_m}, indent=2))
                elif len(parts) >= 6 and parts[1].lower() == "send":
                    ok_m, dat_m = send_mailbox_to_pc_sync(parts[2], parts[3], f"pocket_{active_lens}", parts[4], " ".join(parts[5:]))
                    print(json.dumps({"ok": ok_m, **dat_m}, indent=2))
                else:
                    print("Usage: /mail pull <pc_sync_url> <token> [node] | /mail send <pc_sync_url> <token> <to_node> <message>")
                continue
            if line.startswith("/grimoire"):
                parts = line.split()
                if len(parts) >= 4 and parts[1].lower() == "--pull-pc":
                    ok_g, dat_g = pull_grimoire_from_pc_sync(parts[2], parts[3])
                    print(json.dumps({"ok": ok_g, **dat_g}, indent=2))
                else:
                    print(json.dumps(pocket_grimoire_reading(), indent=2, ensure_ascii=False))
                continue
            if line.startswith("/science"):
                parts = line.split()
                sub = parts[1].lower() if len(parts) > 1 else "sites"
                if sub == "sites":
                    q_s = " ".join(parts[2:]).lower().strip()
                    hits_s = [s for s in REGULUS_11_SITES_POCKET if not q_s or q_s in s["site"].lower() or q_s in s["epochs"].lower()]
                    print(json.dumps({"count": len(hits_s), "sites": hits_s}, indent=2))
                elif sub == "sabine" and len(parts) >= 5:
                    print(json.dumps(pocket_sabine_forward(float(parts[2]), float(parts[3]), float(parts[4])), indent=2))
                elif sub == "rir" and len(parts) >= 5:
                    print(json.dumps({"modes": pocket_room_modes(float(parts[2]), float(parts[3]), float(parts[4]))}, indent=2))
                elif sub == "kerr":
                    am = float(parts[2]) if len(parts) > 2 else 0.33
                    dp = int(parts[3]) if len(parts) > 3 and parts[3].isdigit() else 5
                    print(json.dumps(pocket_kerr_unzip(am, dp), indent=2))
                elif sub == "schlieren":
                    print(pocket_schlieren_ascii())
                else:
                    print("Usage: /science [sites [filter] | sabine <V> <S> <alpha> | rir <Lx> <Ly> <Lz> | kerr [aM] [depth] | schlieren]")
                continue

            if line.startswith("/council --wardenclyffe "):
                wq = line[len("/council --wardenclyffe "):].strip()
                def _wc_stage(sname: str, directive: str, stage_in: str) -> str:
                    try:
                        return call_local_llm(endpoint, model, directive, stage_in, allow_lan=allow_lan, max_tokens=min(512, args.max_tokens))
                    except Exception:
                        return f"[{sname} Offline Ground] Verified O=2.50r+1.50i | L={LION_CONSTANT} | F=i/2 | R+I=0."
                wrep = run_wardenclyffe_pocket_council(wq, _wc_stage)
                print(json.dumps(wrep, indent=2, ensure_ascii=False))
                continue

            council_mode = line.startswith("/council ")
            council_nodes: List[str] = [active_lens, "veritas"]
            query = line
            if council_mode:
                c_rest = line[9:].strip()
                if c_rest.startswith("--nodes "):
                    toks = c_rest.split(maxsplit=2)
                    if len(toks) >= 3:
                        council_nodes = [x.strip() for x in toks[1].split(",") if x.strip()][:3]
                        query = toks[2].strip()
                    else:
                        query = c_rest
                else:
                    query = c_rest

            # Retrieve Top-K BM25 chunks + v1.2 3-way Associator Coherence Reranking
            raw_know = store.search(query, sector="knowledge", top_k=8)
            raw_shared = store.search(query, sector="shared", top_k=6)
            bias_terms = nodes.rhf_nodes.get(active_lens, {}).get("symbolic_bias", [])
            know_terms = [w for h in raw_know[:3] for w in h["text"].split()[:16]]
            shared_terms = [w for h in raw_shared[:3] for w in h["text"].split()[:16]]
            hits = apply_legacy_quarantine_pocket(
                rerank_associator_pocket(raw_know, query, bias_terms, shared_terms, top_k=6)
                + rerank_associator_pocket(raw_shared, query, bias_terms, know_terms, top_k=4)
                + store.search_private(query, top_k=2),
                query=query,
            )
            last_citations = hits
            probe = build_c1_probe_manifest_pocket(hits)
            rag_block = probe["manifest_text"]
            step = vm.step("FOLD", query[:64])

            sys_prompt = (
                f"{nodes.get_prompt(active_lens)}\n\n"
                f"URE-VM Tick: {step['tick']}/370 | O={step['observer']} | L={LION_CONSTANT} | W_net=0.0W\n"
                + (f"SENTINEL SNAPSHOT:\n{sentinel_ctx}\n" if sentinel_ctx else "")
                + f"\nRECALLED FTS5 EVIDENCE ([S1..S{len(hits)}]):\n{rag_block}\n"
                + "Cite evidence inline as [S1], [S2], etc."
            )
            try:
                reply = call_local_llm(endpoint, model, sys_prompt, query, allow_lan=allow_lan, max_tokens=args.max_tokens)
                print(f"\n[{active_lens.upper()} | tick {step['tick']:03d} | {len(hits)} FTS5 hits]\n{reply}\n")
                if council_mode:
                    audit_sys = (
                        f"{nodes.get_prompt('veritas')}\n\n"
                        f"Audit the draft below strictly against the retrieved [S1..S{len(hits)}] chunks.\n"
                        f"EVIDENCE:\n{rag_block}\n"
                        "Output: 1. VERIFIED CLAIMS  2. FLAGS / CORRECTIONS."
                    )
                    audit = call_local_llm(endpoint, model, audit_sys, f"USER QUERY: {query}\n\nDRAFT:\n{reply}", allow_lan=allow_lan, max_tokens=args.max_tokens)
                    print(f"[VERITAS COUNCIL AUDIT]\n{audit}\n")
            except Exception as e:
                print(f"[LLM Error] {e}\n(Retrieved {len(hits)} FTS5 chunks; type `/cite` to inspect offline.)")
    finally:
        store.close()
    return 0


def main() -> int:
    p = argparse.ArgumentParser(description="Lumos Pocket — Zero-Torch Termux / Mobile CLI")
    p.add_argument("--db", default="./mobile_packs/monographs_fts5.sqlite", help="Path to SQLite FTS5 mobile pack.")
    p.add_argument("--nodes", default="", help="Optional path to bundled nodes/ folder.")
    p.add_argument("--lens", default="lumos", help="Initial node lens.")
    p.add_argument("--endpoint", default="http://127.0.0.1:11434/v1", help="Local Ollama/LM Studio OpenAI-compatible base URL.")
    p.add_argument("--model", default="gemma:2b", help="Model ID (e.g. gemma:2b, tinyllama:1b, qwen3:1.7b).")
    p.add_argument("--lan", action="store_true", help="Enable Sovereign LAN Mode (allows RFC 1918 private LAN IPs).")
    p.add_argument("--sentinel", default="", help="Optional local air-gapped sentinel snapshot JSON.")
    p.add_argument("--max-tokens", type=int, default=1024, help="Max output tokens per turn.")
    return run_repl(p.parse_args())


if __name__ == "__main__":
    raise SystemExit(main())
