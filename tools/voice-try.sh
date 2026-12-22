#!/bin/bash
# Which Gemini Live voices exist for AT's model: a short sample of each (voice-samples/<model>_<voice>.wav)
#   GEMINI_API_KEY=... voice-try.sh Laomedeia Puck Autonoe
source ~/vosk-venv/bin/activate 2>/dev/null
cd /mnt/e/at-robot/tools
args=()
for v in "$@"; do args+=("gemini-3.1-flash-live-preview:$v"); done
python3 live-test.py "${args[@]}"
