#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
LLAMA_COMMIT=32bdc3a89e6528d3e419024c833c5dabf32c7541
if [[ ! -f third_party/llama.cpp/include/llama.h ]]; then
    mkdir -p third_party
    curl --fail --location --proto '=https' --tlsv1.2 "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/$LLAMA_COMMIT" -o third_party/llama.tar.gz
    tar -xzf third_party/llama.tar.gz -C third_party
    mv "third_party/llama.cpp-$LLAMA_COMMIT" third_party/llama.cpp
    rm third_party/llama.tar.gz
fi
if [[ ! -f app/libs/sherpa-onnx-1.12.20.aar ]]; then
    mkdir -p app/libs
    curl --fail --location --proto '=https' --tlsv1.2 'https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.20/sherpa-onnx-1.12.20.aar' -o app/libs/sherpa-onnx-1.12.20.aar
fi
sha256sum --check scripts/sherpa.sha256
