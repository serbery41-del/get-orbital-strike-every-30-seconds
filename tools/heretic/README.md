# Heretic CLI

Heretic is a separate third-party Python CLI for modifying language model weights, not part of Leafmotion or an Arena agent skill. The upstream repository is archived.

This workspace uses the PyPI release `heretic-llm==2.1.0`, PyTorch 2.6.0 and torchvision 0.21.0 in `tools/heretic/.venv`. From the repository root:

```sh
./tools/heretic/.venv/bin/heretic --help
```

If the environment is missing, recreate it with `./tools/heretic/install.sh`. Python 3.10+, pip, substantial disk space and access to PyPI are required. The Linux PyPI PyTorch build includes CUDA libraries; for other hardware use a suitable PyTorch build. The `.venv` is ignored and excluded from Arena snapshots, so it may need to be recreated in a new sandbox.

The installation does not include any models or datasets. This sandbox has no detected GPU and cannot reach Hugging Face; provide locally available models and data for any run. Heretic's default configuration suppresses refusals. Follow the model's license and consult upstream documentation before processing model weights.

Upstream: https://github.com/p-e-w/heretic · AGPL-3.0-or-later.
