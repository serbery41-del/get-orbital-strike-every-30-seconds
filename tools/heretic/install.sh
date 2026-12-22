#!/bin/sh
# Recreate the isolated Heretic CLI installation. Does not download model weights.
set -eu
cd "$(dirname "$0")"
python3 -m venv .venv
.venv/bin/python -m pip install --upgrade pip
# Linux PyPI wheels include CUDA libraries. On other hardware, install a
# suitable PyTorch build separately before installing Heretic.
.venv/bin/python -m pip install --no-cache-dir 'torch==2.6.0' 'torchvision==0.21.0' 'heretic-llm==2.1.0'
.venv/bin/python -m pip check
