#!/bin/bash
# Voice samples from Gemini Live (tools/live-test.py), and one spoken question. GEMINI_API_KEY from the environment.
P=$HOME/vosk-venv/bin/python
T=/mnt/e/at-robot/tools/live-test.py
M=gemini-3.1-flash-live-preview
$P $T $M:Aoede $M:Kore $M:Zephyr $M:Despina $M:Sulafat $M:Achernar
$P $T --wav /mnt/e/at-robot/shots/live-q.wav $M:Leda
