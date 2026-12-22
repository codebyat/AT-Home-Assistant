"""Gemini Live (speech to speech) with this key: for each model and voice, one question (text, or a WAV of a spoken
question), the answer's voice saved to voice-samples/<model>_<voice>.wav, and how long until the first sound.
    GEMINI_API_KEY=... live-test.py [--wav q.wav] model:voice ...
The key comes from the environment only."""
import asyncio, base64, json, os, sys, time, wave
import websockets

KEY = os.environ["GEMINI_API_KEY"]
URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
OUT = "/mnt/e/at-robot/voice-samples"
PERSONA = ("You are AT, a small, cute, cheerful robot girl from India who lives on a smart display. Warm, playful, curious. "
           "Speak naturally and expressively, like a friend, in short sentences. Reply in the language the user speaks; "
           "mix Hindi and English if they do.")
QUESTION = "Hi AT! Mujhe ek chhota sa joke sunao, and tell me how your day was."

async def one(model, voice, wav):
    t0 = time.time()
    async with websockets.connect(URL, additional_headers={"x-goog-api-key": KEY}, max_size=None) as ws:
        await ws.send(json.dumps({"setup": {
            "model": f"models/{model}",
            "generationConfig": {"responseModalities": ["AUDIO"],
                                 "speechConfig": {"voiceConfig": {"prebuiltVoiceConfig": {"voiceName": voice}}}},
            "systemInstruction": {"parts": [{"text": PERSONA}]},
            "outputAudioTranscription": {}, "inputAudioTranscription": {},
        }}))
        msg = json.loads(await ws.recv())
        if "setupComplete" not in msg:
            return f"setup failed: {str(msg)[:200]}"
        t_setup = time.time() - t0
        t1 = time.time()
        if wav:
            w = wave.open(wav); pcm = w.readframes(w.getnframes())
            for i in range(0, len(pcm), 3200):            # 100 ms pieces, as the Echo would send them
                await ws.send(json.dumps({"realtimeInput": {"audio": {"data": base64.b64encode(pcm[i:i + 3200]).decode(), "mimeType": "audio/pcm;rate=16000"}}}))
            await ws.send(json.dumps({"realtimeInput": {"audioStreamEnd": True}}))
        else:
            await ws.send(json.dumps({"clientContent": {"turns": [{"role": "user", "parts": [{"text": QUESTION}]}], "turnComplete": True}}))
        audio = bytearray(); first = None; said = ""; heard = ""
        while True:
            try:
                msg = json.loads(await asyncio.wait_for(ws.recv(), 30))
            except asyncio.TimeoutError:
                break
            sc = msg.get("serverContent", {})
            for p in sc.get("modelTurn", {}).get("parts", []):
                d = p.get("inlineData")
                if d:
                    if first is None: first = time.time() - t1
                    audio += base64.b64decode(d["data"])
            said += sc.get("outputTranscription", {}).get("text", "")
            heard += sc.get("inputTranscription", {}).get("text", "")
            if sc.get("turnComplete"): break
        os.makedirs(OUT, exist_ok=True)
        name = f"{OUT}/{model}_{voice}.wav"
        o = wave.open(name, "w"); o.setnchannels(1); o.setsampwidth(2); o.setframerate(24000); o.writeframes(bytes(audio)); o.close()
        return (f"connect {t_setup:.1f}s, first sound {first if first is None else round(first, 1)}s, "
                f"{len(audio) / 48000:.1f}s of voice; heard: {heard.strip()[:60]!r}; said: {said.strip()[:90]!r}")

async def main():
    args = sys.argv[1:]; wav = None
    if args and args[0] == "--wav": wav = args[1]; args = args[2:]
    for mv in args:
        m, v = mv.split(":")
        try:
            r = await one(m, v, wav)
        except Exception as e:
            r = f"ERROR {type(e).__name__}: {str(e)[:200]}"
        print(f"{m:42} {v:12} {r}", flush=True)

asyncio.run(main())
