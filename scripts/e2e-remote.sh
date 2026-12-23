#!/usr/bin/env bash
set -euo pipefail

REMOTE_HOST="${REMOTE_HOST:-surf-ai}"
REMOTE_TS_IP="${REMOTE_TS_IP:-100.94.13.122}"
AVD_NAME="${AVD_NAME:-keyturn_ci}"
EMU_PORT="${EMU_PORT:-5556}"
ADB_PORT=$((EMU_PORT + 1))
ADB="${ADB:-$HOME/Android/Sdk/platform-tools/adb}"

if [ -z "${JAVA_HOME:-}" ]; then
  if [ -d "$HOME/.local/jdk-17" ]; then
    export JAVA_HOME="$HOME/.local/jdk-17"
  elif [ -d "/home/aaron/Android/jdk/jdk-21.0.13+9" ]; then
    export JAVA_HOME="/home/aaron/Android/jdk/jdk-21.0.13+9"
  fi
fi

if [ "${USE_LOCAL_DEVICE:-0}" = "1" ]; then
  SERIAL="${ANDROID_SERIAL:-100.94.13.122:5555}"
  "$ADB" connect "$SERIAL" >/dev/null 2>&1 || true
  ANDROID_SERIAL="$SERIAL" ./gradlew connectedDebugAndroidTest
  exit 0
fi

cleanup() {
  "$ADB" disconnect "${REMOTE_TS_IP}:${ADB_PORT}" >/dev/null 2>&1 || true
  ssh -o BatchMode=yes "$REMOTE_HOST" "
    export PATH=\"\$HOME/Library/Android/sdk/platform-tools:\$PATH\"
    adb -s emulator-${EMU_PORT} emu kill >/dev/null 2>&1 || true
    pkill -f \"adb-ts-forwarder-${ADB_PORT}\\.py\" >/dev/null 2>&1 || true
    rm -f /tmp/adb-ts-forwarder-${ADB_PORT}.py
  " >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "Starting ephemeral headless emulator-${EMU_PORT} (${AVD_NAME}) on ${REMOTE_HOST}..."
ssh -o BatchMode=yes "$REMOTE_HOST" "
  set -euo pipefail
  export PATH=\"\$HOME/Library/Android/sdk/emulator:\$HOME/Library/Android/sdk/platform-tools:\$PATH\"

  adb -s emulator-${EMU_PORT} emu kill >/dev/null 2>&1 || true
  pkill -f \"adb-ts-forwarder-${ADB_PORT}\\.py\" >/dev/null 2>&1 || true
  sleep 1

  nohup emulator -avd \"${AVD_NAME}\" -port \"${EMU_PORT}\" -no-window -no-snapshot-save -no-snapshot-load -no-audio -no-metrics -memory 1536 > /tmp/android-emulator-${EMU_PORT}.log 2>&1 </dev/null &
  EMU_PID=\$!

  booted=0
  for i in \$(seq 1 60); do
    if ! kill -0 \"\$EMU_PID\" 2>/dev/null; then
      echo \"Ephemeral emulator-${EMU_PORT} exited early\" >&2
      tail -n 25 /tmp/android-emulator-${EMU_PORT}.log >&2 || true
      exit 1
    fi
    if [ \"\$(adb -s emulator-${EMU_PORT} shell getprop sys.boot_completed 2>/dev/null | tr -d '\\r')\" = \"1\" ]; then
      booted=1
      break
    fi
    sleep 2
  done
  if [ \"\$booted\" != \"1\" ]; then
    echo \"Ephemeral emulator-${EMU_PORT} failed to finish booting within 120s\" >&2
    tail -n 25 /tmp/android-emulator-${EMU_PORT}.log >&2 || true
    exit 1
  fi

  cat << 'PYEOF' > /tmp/adb-ts-forwarder-${ADB_PORT}.py
import socket, threading

LISTEN_HOST, LISTEN_PORT = \"${REMOTE_TS_IP}\", ${ADB_PORT}
TARGET_HOST, TARGET_PORT = \"127.0.0.1\", ${ADB_PORT}

def pipe(src, dst):
    try:
        while True:
            data = src.recv(65536)
            if not data:
                break
            dst.sendall(data)
    except Exception:
        pass
    finally:
        for s in (src, dst):
            try:
                s.close()
            except Exception:
                pass

def handle(client):
    try:
        upstream = socket.create_connection((TARGET_HOST, TARGET_PORT), timeout=5)
    except Exception:
        client.close()
        return
    threading.Thread(target=pipe, args=(client, upstream), daemon=True).start()
    threading.Thread(target=pipe, args=(upstream, client), daemon=True).start()

srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind((LISTEN_HOST, LISTEN_PORT))
srv.listen(16)
while True:
    c, _ = srv.accept()
    threading.Thread(target=handle, args=(c,), daemon=True).start()
PYEOF
  nohup python3 /tmp/adb-ts-forwarder-${ADB_PORT}.py > /tmp/adb-ts-forwarder-${ADB_PORT}.log 2>&1 </dev/null &
  sleep 1
"

"$ADB" connect "${REMOTE_TS_IP}:${ADB_PORT}"
ANDROID_SERIAL="${REMOTE_TS_IP}:${ADB_PORT}" ./gradlew connectedDebugAndroidTest
