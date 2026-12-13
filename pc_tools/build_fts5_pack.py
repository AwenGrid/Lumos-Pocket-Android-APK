#!/usr/bin/env python3
"""
build_fts5_pack.py — Standalone Bring-Your-Own-Memory SQLite FTS5 Pack Builder for Lumos Pocket.

Turns ANY folder of your own `.md`, `.txt`, `.json`, or `.pdf` files into a clean, single-file,
VACUUMed `.sqlite` FTS5 pack ready to import into the Lumos Pocket Android APK or Termux CLI.

Requirements:
  - Python 3.9+ standard library (for .md / .txt / .json files)
  - Optional: `pip install pymupdf` (only if indexing `.pdf` files)

Usage:
  python3 pc_tools/build_fts5_pack.py --input ./my_notes_and_pdfs --out ./my_memory_fts5.sqlite
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sqlite3
import time
from pathlib import Path
from typing import Iterable, List, Tuple


def chunk_text(text: str, max_chars: int = 900, overlap: int = 120) -> List[str]:
    clean = " ".join(text.split())
    if not clean:
        return []
    if len(clean) <= max_chars:
        return [clean]
    out: List[str] = []
    start = 0
    step = max(200, max_chars - overlap)
    while start < len(clean):
        piece = clean[start : start + max_chars].strip()
        if piece:
            out.append(piece)
        start += step
    return out


def extract_file_chunks(path: Path) -> List[Tuple[str, dict]]:
    ext = path.suffix.lower()
    rows: List[Tuple[str, dict]] = []
    if ext in (".md", ".txt", ".json", ".csv", ".py"):
        raw = path.read_text(encoding="utf-8", errors="replace")
        for i, ch in enumerate(chunk_text(raw)):
            rows.append((ch, {"file": path.name, "chunk": i, "source_type": ext.lstrip(".")}))
    elif ext == ".pdf":
        try:
            import fitz  # type: ignore
        except ImportError:
            print(f"[Skip PDF] Install `pymupdf` (`pip install pymupdf`) to index {path.name}")
            return []
        doc = fitz.open(str(path))
        try:
            for pno in range(len(doc)):
                txt = doc[pno].get_text("text")
                for i, ch in enumerate(chunk_text(txt)):
                    rows.append((ch, {"file": path.name, "page": pno + 1, "chunk": i, "source_type": "pdf"}))
        finally:
            doc.close()
    return rows


def build_pack(input_dir: Path, out_db: Path, sector: str = "knowledge") -> dict:
    if out_db.exists():
        out_db.unlink()
    out_db.parent.mkdir(parents=True, exist_ok=True)

    conn = sqlite3.connect(str(out_db))
    try:
        conn.execute("PRAGMA journal_mode=DELETE;")
        conn.execute("PRAGMA synchronous=OFF;")
        conn.execute(
            """
            CREATE VIRTUAL TABLE memory_fts
            USING fts5(sector UNINDEXED, ledger_idx UNINDEXED, text, meta_json UNINDEXED, tokenize='unicode61');
            """
        )
        conn.execute(
            """
            CREATE TABLE sector_counts (
                sector TEXT PRIMARY KEY,
                indexed_count INTEGER NOT NULL DEFAULT 0
            );
            """
        )
        conn.execute(
            """
            CREATE TABLE pack_metadata (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            """
        )
        conn.execute(
            """
            CREATE VIRTUAL TABLE private_mobile_fts
            USING fts5(note_id UNINDEXED, created_ts UNINDEXED, lens UNINDEXED, text, meta_json UNINDEXED, tokenize='unicode61');
            """
        )

        idx = 0
        files_indexed = 0
        supported = {".md", ".txt", ".json", ".csv", ".pdf"}
        for f in sorted(input_dir.rglob("*")):
            if not f.is_file() or f.suffix.lower() not in supported:
                continue
            chunks = extract_file_chunks(f)
            if not chunks:
                continue
            files_indexed += 1
            batch = []
            for txt, meta in chunks:
                batch.append((sector, idx, txt, json.dumps(meta, ensure_ascii=False)))
                idx += 1
            conn.executemany(
                "INSERT INTO memory_fts (sector, ledger_idx, text, meta_json) VALUES (?, ?, ?, ?)",
                batch,
            )

        conn.execute("INSERT INTO sector_counts (sector, indexed_count) VALUES (?, ?)", (sector, idx))
        conn.execute("INSERT INTO pack_metadata (key, value) VALUES (?, ?)", ("schema_version", "lumos_pocket_fts5_v1"))
        conn.execute("INSERT INTO pack_metadata (key, value) VALUES (?, ?)", ("exported_utc", time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())))
        conn.commit()
        conn.execute("INSERT INTO memory_fts(memory_fts) VALUES('optimize');")
        conn.commit()
        conn.execute("VACUUM;")
        conn.commit()
    finally:
        conn.close()

    h = hashlib.sha256(out_db.read_bytes()).hexdigest()
    return {
        "out_db": str(out_db),
        "files_indexed": files_indexed,
        "chunks": idx,
        "size_mb": round(out_db.stat().st_size / (1024 * 1024), 2),
        "sha256": h,
    }


def main() -> int:
    p = argparse.ArgumentParser(description="Build your own SQLite FTS5 memory pack for Lumos Pocket.")
    p.add_argument("--input", required=True, help="Folder of your .md, .txt, .json, or .pdf files.")
    p.add_argument("--out", default="./my_memory_fts5.sqlite", help="Output .sqlite pack file path.")
    p.add_argument("--sector", choices=["knowledge", "shared"], default="knowledge", help="Target sector name.")
    args = p.parse_args()
    report = build_pack(Path(args.input), Path(args.out), sector=args.sector)
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
