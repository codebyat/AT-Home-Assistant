#!/bin/bash
# The Edge read-aloud constants the working edge-tts (in the openai-edge-tts container) uses today
docker exec -i openai-edge-tts python - <<'EOF'
import edge_tts, inspect
from edge_tts import constants, drm
print("edge_tts", edge_tts.__version__)
for k in dir(constants):
    if k.isupper(): print(k, "=", repr(getattr(constants, k)))
print(inspect.getsource(drm))
EOF
