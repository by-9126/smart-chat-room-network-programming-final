"""Train and evaluate a reproducible TF-IDF + Logistic Regression moderation model."""
from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import json
import re
from collections import Counter
from pathlib import Path
from typing import TextIO

import joblib
import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (accuracy_score, confusion_matrix, f1_score,
                             precision_recall_curve, precision_score, recall_score)
from sklearn.model_selection import train_test_split
from sklearn.pipeline import Pipeline


RANDOM_SEED = 42
DATASET_REPOSITORY = "Heliosoph/Jigsaw-Toxic-Comments"
DATASET_LICENSE = "CC0-1.0 (Jigsaw dataset); source comments are from Wikipedia talk pages (CC BY-SA 3.0)"
PIPELINE_CONFIG = {
    "vectorizer": {"ngram_range": [1, 2], "min_df": 2, "max_features": 80000, "sublinear_tf": True},
    "classifier": {"C": 4.0, "max_iter": 1000, "class_weight": "balanced", "solver": "liblinear"},
}


def open_csv(path: Path) -> TextIO:
    if path.suffix.lower() == ".gz":
        return gzip.open(path, "rt", encoding="utf-8", newline="")
    return path.open("r", encoding="utf-8-sig", newline="")


def normalize_for_dedup(text: str) -> str:
    return re.sub(r"\s+", " ", text.casefold()).strip()


def read_dataset(path: Path) -> tuple[list[str], np.ndarray, dict[str, int]]:
    if not path.is_file():
        raise FileNotFoundError(f"Dataset not found: {path}. Read DATASET.md, then run download_dataset.py.")
    texts: list[str] = []
    labels: list[int] = []
    seen: set[str] = set()
    rows = blank = duplicates = 0
    with open_csv(path) as stream:
        reader = csv.DictReader(stream)
        if not reader.fieldnames or "toxic" not in reader.fieldnames:
            raise ValueError("Expected a Jigsaw train CSV with a 'toxic' column.")
        text_column = "comment_text" if "comment_text" in reader.fieldnames else "text" if "text" in reader.fieldnames else None
        if text_column is None:
            raise ValueError("Expected a 'comment_text' or 'text' column.")
        for row in reader:
            rows += 1
            text = (row.get(text_column) or "").strip()
            if not text:
                blank += 1
                continue
            key = normalize_for_dedup(text)
            if key in seen:
                duplicates += 1
                continue
            try:
                label = int(float(row["toxic"]))
            except (TypeError, ValueError, KeyError) as exc:
                raise ValueError(f"Invalid toxic label at input row {rows + 1}.") from exc
            if label not in (0, 1):
                continue
            seen.add(key)
            texts.append(text)
            labels.append(label)
    y = np.asarray(labels, dtype=np.int8)
    counts = Counter(labels)
    if len(texts) < 100 or min(counts.get(0, 0), counts.get(1, 0)) < 20:
        raise ValueError(f"Need at least 100 usable rows and 20 per class; got {len(texts)} rows, {dict(counts)}.")
    return texts, y, {"source_rows": rows, "blank_rows": blank, "exact_normalized_duplicates_removed": duplicates,
                      "usable_rows": len(texts), "clean": counts.get(0, 0), "toxic": counts.get(1, 0)}


def make_pipeline() -> Pipeline:
    return Pipeline([
        ("tfidf", TfidfVectorizer(ngram_range=(1, 2), min_df=2, max_features=80000,
                                  sublinear_tf=True, dtype=np.float32)),
        ("logreg", LogisticRegression(C=4.0, max_iter=1000, class_weight="balanced", solver="liblinear",
                                      random_state=RANDOM_SEED)),
    ])


def select_threshold(y_true: np.ndarray, probabilities: np.ndarray) -> tuple[float, dict[str, float]]:
    precision, recall, thresholds = precision_recall_curve(y_true, probabilities)
    if thresholds.size == 0:
        return 0.5, {"validation_f1": 0.0, "validation_precision": 0.0, "validation_recall": 0.0}
    f1 = 2 * precision[:-1] * recall[:-1] / np.maximum(precision[:-1] + recall[:-1], 1e-12)
    best = np.flatnonzero(np.isclose(f1, f1.max()))
    # Prefer the larger threshold among ties to reduce unnecessary blocking.
    index = best[np.argmax(thresholds[best])]
    return float(thresholds[index]), {"validation_f1": float(f1[index]),
                                      "validation_precision": float(precision[index]),
                                      "validation_recall": float(recall[index])}


def binary_metrics(y_true: np.ndarray, probabilities: np.ndarray, threshold: float) -> dict[str, object]:
    predictions = (probabilities >= threshold).astype(np.int8)
    matrix = confusion_matrix(y_true, predictions, labels=[0, 1]).tolist()
    return {
        "accuracy": float(accuracy_score(y_true, predictions)),
        "precision": float(precision_score(y_true, predictions, zero_division=0)),
        "recall": float(recall_score(y_true, predictions, zero_division=0)),
        "f1": float(f1_score(y_true, predictions, zero_division=0)),
        "confusion_matrix_labels_0_1": matrix,
    }


def train(input_path: Path, model_path: Path, metrics_path: Path) -> dict[str, object]:
    texts, labels, data_counts = read_dataset(input_path)
    x_train, x_holdout, y_train, y_holdout = train_test_split(
        texts, labels, test_size=0.30, random_state=RANDOM_SEED, stratify=labels)
    x_valid, x_test, y_valid, y_test = train_test_split(
        x_holdout, y_holdout, test_size=0.50, random_state=RANDOM_SEED, stratify=y_holdout)

    def label_counts(values: np.ndarray) -> dict[str, int]:
        counts = Counter(int(v) for v in values)
        return {"clean": counts.get(0, 0), "toxic": counts.get(1, 0)}

    pipeline = make_pipeline()
    pipeline.fit(x_train, y_train)  # TF-IDF vocabulary is fitted on training rows only.
    positive_class = list(pipeline.named_steps["logreg"].classes_).index(1)
    validation_probabilities = pipeline.predict_proba(x_valid)[:, positive_class]
    threshold, validation_metrics = select_threshold(y_valid, validation_probabilities)
    test_probabilities = pipeline.predict_proba(x_test)[:, positive_class]
    test_metrics = binary_metrics(y_test, test_probabilities, threshold)

    data_sha256 = hashlib.sha256(input_path.read_bytes()).hexdigest()
    version_source = json.dumps({"data_sha256": data_sha256, "seed": RANDOM_SEED,
                                 "pipeline": PIPELINE_CONFIG, "threshold": threshold}, sort_keys=True)
    model_version = hashlib.sha256(version_source.encode("utf-8")).hexdigest()[:12]
    source_manifest_path = input_path.with_suffix(input_path.suffix + ".source.json")
    source_manifest = json.loads(source_manifest_path.read_text(encoding="utf-8")) if source_manifest_path.exists() else {}
    metrics: dict[str, object] = {
        "model_version": model_version,
        "dataset": {"repository": source_manifest.get("repository", DATASET_REPOSITORY),
                    "revision": source_manifest.get("revision", "unknown; see SHA-256"),
                    "source_url": source_manifest.get("url"),
                    "license": source_manifest.get("license", DATASET_LICENSE),
                    "input_file": input_path.name, "sha256": data_sha256,
                    **data_counts, "split_rows": {"train": len(x_train), "validation": len(x_valid), "test": len(x_test)},
                    "split_label_counts": {"train": label_counts(y_train), "validation": label_counts(y_valid),
                                           "test": label_counts(y_test)},
                    "random_seed": RANDOM_SEED,
                    "label_definition": "toxic=1; clean=0; Jigsaw toxic flag used as binary target"},
        "pipeline": PIPELINE_CONFIG,
        "threshold": threshold,
        "validation_metrics_at_threshold": validation_metrics,
        "test_metrics": test_metrics,
    }
    model_path.parent.mkdir(parents=True, exist_ok=True)
    metrics_path.parent.mkdir(parents=True, exist_ok=True)
    joblib.dump({"pipeline": pipeline, "threshold": threshold, "model_version": model_version}, model_path, compress=3)
    metrics_path.write_text(json.dumps(metrics, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return metrics


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, default=Path("data/source/train.csv.gz"))
    parser.add_argument("--model", type=Path, default=Path("models/moderation.joblib"))
    parser.add_argument("--metrics", type=Path, default=Path("metrics.json"))
    args = parser.parse_args()
    metrics = train(args.input, args.model, args.metrics)
    print(json.dumps(metrics["test_metrics"], indent=2))
    print(f"Threshold: {metrics['threshold']:.6f}; model: {metrics['model_version']}")


if __name__ == "__main__":
    main()
