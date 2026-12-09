#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

VOLE_DIR="${HOME}/.vole"
WORKSPACE_DIR="${VOLE_DIR}/workspace"
SECRET_FILE="${VOLE_DIR}/.vole_secret"
PORT="${VOLE_PORT:-8765}"

echo "[Vole] Setting up Termux bridge..."
pkg update -y >/dev/null 2>&1 || true
pkg install -y python termux-api >/dev/null 2>&1 || true

mkdir -p "${VOLE_DIR}" "${WORKSPACE_DIR}"
chmod 700 "${VOLE_DIR}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cp "${SCRIPT_DIR}/vole_bridge.py" "${VOLE_DIR}/vole_bridge.py"
cp "${SCRIPT_DIR}/policy.py" "${VOLE_DIR}/policy.py"
chmod 600 "${VOLE_DIR}/vole_bridge.py" "${VOLE_DIR}/policy.py"

if [ ! -f "${SECRET_FILE}" ]; then
  umask 077
  python3 -c "import secrets; print(secrets.token_hex(32))" > "${SECRET_FILE}"
  chmod 600 "${SECRET_FILE}"
fi

# Optional Termux:Boot auto-start script
mkdir -p "${HOME}/.termux/boot"
cat > "${HOME}/.termux/boot/start-vole-bridge.sh" << 'EOF'
#!/data/data/com.termux/files/usr/bin/bash
termux-wake-lock || true
nohup python3 "${HOME}/.vole/vole_bridge.py" > "${HOME}/.vole/bridge.log" 2>&1 &
EOF
chmod 700 "${HOME}/.termux/boot/start-vole-bridge.sh"

echo ""
echo "[Vole] Bridge installed."
echo "  Endpoint:  http://127.0.0.1:${PORT}"
echo "  Workspace: ${WORKSPACE_DIR}"
echo "  Token:     $(cat "${SECRET_FILE}")"
echo ""
echo "Paste that token into Vole -> Control Center -> Termux Bridge."
echo "Starting bridge now (Ctrl+C to stop)..."
exec python3 "${VOLE_DIR}/vole_bridge.py"
