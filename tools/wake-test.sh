#!/bin/bash
# What the wake word model makes of a recording, with AT's own grammar and without one (all it can hear):
#   wake-test.sh <16 kHz mono wav>...
set -e
VENV=$HOME/vosk-venv
if [ ! -x "$VENV/bin/python" ]; then python3 -m venv "$VENV" >/dev/null && "$VENV/bin/pip" -q install vosk >/dev/null; fi
"$VENV/bin/python" - "$@" <<'EOF'
import json, sys, wave
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
m = Model("/mnt/e/android-dev/models/vosk-model-small-en-in-0.4")
G = '["hey a t", "hey eighty", "hey at", "hi a t", "[unk]"]'
for f in sys.argv[1:]:
    for name, grammar in (("grammar", G), ("free", None)):
        w = wave.open(f)
        r = KaldiRecognizer(m, w.getframerate(), grammar) if grammar else KaldiRecognizer(m, w.getframerate())
        out = []
        while True:
            d = w.readframes(1600)
            if not d: break
            if r.AcceptWaveform(d): out.append(json.loads(r.Result()).get("text", ""))
        out.append(json.loads(r.FinalResult()).get("text", ""))
        print(f"{f.split('/')[-1]:14} {name:8} -> {' | '.join(x for x in out if x)}")
EOF
