# Moderation dataset provenance

## Selected corpus

- **Dataset:** Jigsaw Toxic Comment Classification Challenge, English training file (`train.csv.gz`).
- **Source mirror:** `Heliosoph/Jigsaw-Toxic-Comments` on Hugging Face; the mirror states that its three gzip CSVs match the original Kaggle release byte-for-byte after decompression.
- **License:** Dataset card declares CC0 1.0. The comments originate from Wikipedia talk-page revision history, whose underlying text is CC BY-SA 3.0. Keep attribution/provenance with any redistribution and follow the upstream terms.
- **Labels:** `toxic=1` is the binary positive class; `toxic=0` is clean. Other independent labels are not combined into a different claim.
- **Language/domain:** English Wikipedia talk-page discussions. This is a limitation for a Vietnamese chat app; it does not establish Vietnamese moderation performance.
- **Label process/limitations:** Jigsaw labels reflect multiple crowd ratings collapsed into binary labels; toxicity is contextual and noisy, and the source is imbalanced. The model can inherit identity and dialect bias. A predicted probability is a model score, not certainty.
- **Local handling:** Download into `data/source/`, which is git-ignored. `download_dataset.py` writes a SHA-256 sidecar. Do not add raw comments or personal chat logs to Git.

The Vietnamese candidates reviewed during implementation were not used: one has a research-only statement, and others are gated or have unclear upstream licensing. Do not treat a mirror's repository license as overriding the original data terms. A Vietnamese corpus with clear permissions can replace this source later and must be re-evaluated from scratch.

## Reproduce

```powershell
python -m pip install -r requirements.txt
python download_dataset.py
python train_model.py --input data/source/train.csv.gz
```

The training script removes blank rows and exact duplicates after case-folding and whitespace normalization, then makes deterministic stratified 70/15/15 train/validation/test splits. It fits TF-IDF only on train, selects a threshold by validation F1 (breaking ties toward the higher threshold), evaluates once on test, and writes the actual metrics and data hash to `metrics.json`. It does not manufacture replacement rows or report numbers if the source file is missing.
