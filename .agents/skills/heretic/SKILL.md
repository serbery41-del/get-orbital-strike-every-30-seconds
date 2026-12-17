---
name: heretic
description: Help users install, configure, and run the Heretic command-line tool for modifying supported local language models.
---

# Heretic

Heretic is a third-party Python CLI that modifies model weights; it is not an agent skill itself. The upstream repository was archived, and this guide is locally authored rather than an upstream-provided skill.

- Upstream: https://github.com/p-e-w/heretic
- Python 3.10+ and an appropriate PyTorch 2.6+ installation are required. Choose the PyTorch build for the user's hardware.
- Heretic's default configuration suppresses refusals. Explain that behavior and confirm the user's desired configuration before processing a model.
- Use models the user is authorized to modify and respect model licenses. Back up the source model and save results separately.
- Models and datasets are not included. Check whether the environment has access to the requested model and required data; do not assume a GPU or network availability.

## Workflow

1. Confirm the model, intended modification, available hardware, and output location. Check for an existing installation before changing the environment.
2. If installation is requested, use an isolated Python environment and install an appropriate PyTorch build plus the `heretic-llm` package. The latest release checked when writing this guide was 2.1.0. Verify the version before pinning a different release.
3. Inspect the available CLI options with `heretic --help` and review the upstream configuration documentation for the installed version. Heretic 1.x configurations are not compatible with 2.x.
4. Run only with the user's specified model and configuration. Report any missing dependencies, insufficient resources, download failures, and whether an actual model run was verified.

Installing this guide alone does not install the Heretic CLI, models, datasets, or GPU drivers.
