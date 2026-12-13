#!/data/data/com.termux/files/usr/bin/bash
# setup_termux.sh — One-shot Termux Pocket Edition bootstrap (Zero Torch / Zero FAISS)
set -e

echo "=== Lumos Pocket (Termux Edition) Bootstrap ==="
pkg update -y && pkg upgrade -y
pkg install -y python sqlite proot-distro

echo "[1/3] Checking Python sqlite3 FTS5 support..."
python3 -c "import sqlite3; c=sqlite3.connect(':memory:'); c.execute('CREATE VIRTUAL TABLE t USING fts5(x)'); print('FTS5 OK!')"

echo "[2/3] Optional Ollama inside Debian proot-distro (for 1B-2B local GGUF inference):"
echo "  proot-distro install debian"
echo "  proot-distro login debian -- bash -c 'curl -fsSL https://ollama.com/install.sh | sh'"
echo "  proot-distro login debian -- ollama pull gemma:2b"

echo "[3/3] Launch Lumos Pocket CLI:"
echo "  python3 lumos_pocket_cli.py --db ../mobile_packs/monographs_fts5.sqlite --model gemma:2b"
echo "Or point at your PC over Wi-Fi (Sovereign LAN Mode):"
echo "  python3 lumos_pocket_cli.py --db ../mobile_packs/monographs_fts5.sqlite --lan --endpoint http://192.168.1.X:1234/v1 --model openai/gpt-oss-20b"
