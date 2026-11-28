# FireRedVAD

`firered_vad_16k.bin` is derived from the non-streaming 16 kHz Voice Activity
Detection model of FireRedVAD (https://github.com/FireRedTeam/FireRedVAD,
https://huggingface.co/FireRedTeam/FireRedVAD, ONNX export from
https://huggingface.co/twmht/FireRedVAD-VAD-onnx): its 80-bin CMVN statistics
and DFSMN weights exported by `tools/export_firered.py` (CMVN as float32,
weights as float16) so the app can run the model in pure Kotlin without ONNX
Runtime. The .onnx and cmvn.ark are kept in `app/src/test/resources/vad`, where
the unit tests verify the Kotlin port frame by frame against ONNX Runtime.

Licensed under the Apache License, Version 2.0:

Copyright 2026 Xiaohongshu (FireRedTeam)

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
