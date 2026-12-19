#!/bin/sh
set -eu

# Colima exposes the host Ollama service through host.lima.internal. The
# application intentionally only connects to loopback, so forwarding is
# opt-in for a local model evaluation and never used for external scans.
if [ "${HUNTASSIST_EVAL_USE_OLLAMA:-0}" = "1" ]; then
    socat TCP-LISTEN:11434,bind=127.0.0.1,fork,reuseaddr TCP:host.lima.internal:11434 &
    export HUNTASSIST_OLLAMA_MODEL="${HUNTASSIST_OLLAMA_MODEL:-qwen3:4b}"
fi

exec "$@"
