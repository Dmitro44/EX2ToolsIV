# Third-party notices

The original EX2ToolsIV source code is licensed under the GNU General Public
License v3.0 (see `LICENSE`). The following components keep their own licenses.

## Open-source libraries

- AndroidX AppCompat, Core, ConstraintLayout, RecyclerView — Apache License 2.0
- Material Components for Android — Apache License 2.0
- ZXing Core — Apache License 2.0
- tinyasr (https://github.com/dkaraush/tinyasr) — GNU General Public License v3.0 or later;
  built into `libtinyasr.so` (`tools/tinyasr-jni`)
- Silero VAD (packaged as `assets/tinyasr/silero_vad.onnx.gz`) — MIT License
- Orbitron font — SIL Open Font License 1.1 (`licenses/orbitron-OFL.txt`)

## Bundled third-party apps

- Star Android Auto & Apple CarPlay (`br.com.starapps.staraacp`) and
  Star ViperFX Equalizer (`br.com.starapps.viper`) from StarApps
  (https://starapps.com.br) are bundled in `app/src/main/assets/starapps/`
  and installed on demand with the author's permission. Their APKs are
  redistributed unmodified.

The corresponding license texts are available from the upstream projects and
from the Gradle dependency artifacts.

## Models and media

- Google Material Symbols Outlined (`nightlight` and `sunny`), adapted as Android vectors.
  [Source and Apache License 2.0](https://github.com/google/material-design-icons).

- `app/src/main/assets/tinyasr/en-ru-uk.tzf.gz` — quantized tinyasr speech-recognition
  model (TelegramMessenger/TinyASR on HuggingFace), licensed under GPL-3.0-or-later, together
  with its Silero VAD model (`silero_vad.onnx.gz`, MIT). Check the upstream licenses before
  redistributing this repository or an APK built from it.
- `app/src/main/assets/lock_sounds` — demo WAV assets. Their redistribution
  rights are not confirmed by the project authors. Replace them with your own
  assets if you publish a fork.
- Background images and some visual assets are included as demo/UI material.
  Their redistribution rights are not confirmed by the project authors.
  Replace them with your own assets if you publish a fork.
- `preview.jpg` is a screenshot of the app interface. The car render and
  background artwork visible in it follow the same asset-rights caveat.

If you are a rights holder and believe an asset should not be distributed,
open an issue and it will be reviewed.
