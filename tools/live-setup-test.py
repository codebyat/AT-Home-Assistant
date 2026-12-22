"""Does Gemini Live accept AT's setup (tools, Google Search, voice activity settings)? Each variant: setupComplete, or
the server's close reason. GEMINI_API_KEY from the environment."""
import asyncio, json, os
import websockets

URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
KEY = os.environ["GEMINI_API_KEY"]
M = "models/gemini-3.1-flash-live-preview"
fn = {"functionDeclarations": [
    {"name": "set_face", "description": "Show how you feel.", "parameters": {"type": "OBJECT", "properties": {
        "emotion": {"type": "STRING", "description": "feeling", "enum": ["happy", "sad"]}}, "required": ["emotion"]}},
    {"name": "stop_ringing", "description": "Stop a ringing timer.", "parameters": {"type": "OBJECT", "properties": {}, "required": []}}]}
base = {"model": M, "generationConfig": {"responseModalities": ["AUDIO"],
        "speechConfig": {"voiceConfig": {"prebuiltVoiceConfig": {"voiceName": "Leda"}}}},
        "systemInstruction": {"parts": [{"text": "You are AT."}]},
        "inputAudioTranscription": {}, "outputAudioTranscription": {}}
variants = {
    "plain": {},
    "functions": {"tools": [fn]},
    "search": {"tools": [{"googleSearch": {}}]},
    "functions+search": {"tools": [fn, {"googleSearch": {}}]},
    "vad": {"realtimeInputConfig": {"automaticActivityDetection": {"silenceDurationMs": 700, "prefixPaddingMs": 200}}},
}

async def test(name, extra):
    async with websockets.connect(URL, additional_headers={"x-goog-api-key": KEY}) as ws:
        await ws.send(json.dumps({"setup": {**base, **extra}}))
        try:
            m = await asyncio.wait_for(ws.recv(), 10)
            return "ok" if "setupComplete" in json.loads(m) else str(m)[:150]
        except websockets.ConnectionClosed as e:
            return f"closed {e.code}: {e.reason[:200]}"
        except asyncio.TimeoutError:
            return "no answer in 10 s"

async def main():
    for n, x in variants.items():
        try: r = await test(n, x)
        except Exception as e: r = f"ERROR {e}"
        print(f"{n:18} {r}", flush=True)

asyncio.run(main())
