#!/bin/bash
# Vosk for the PC tests (tools/wake-test.sh), in ~/vosk-venv: no system packages, no sudo
set -e
if [ ! -x ~/vosk-venv/bin/python ] || ! ~/vosk-venv/bin/python -c 'import vosk' 2>/dev/null; then
  rm -rf ~/vosk-venv
  python3 -m venv --without-pip ~/vosk-venv
  curl -sS https://bootstrap.pypa.io/get-pip.py -o /tmp/get-pip.py
  ~/vosk-venv/bin/python /tmp/get-pip.py -q
  ~/vosk-venv/bin/python -m pip install -q vosk
fi
~/vosk-venv/bin/python -c 'import vosk; print("vosk ready")'
