#!/usr/bin/env python3
"""Calibrate offline suggestion thresholds from pre-aggregated, approved feedback.

Input contains disjoint training and holdout counts by expert and confidence score.
It has no device records, notification text, identifiers, or collection endpoint.
The output is a review candidate for source-pinned weights.
"""
import argparse
from fractions import Fraction
from pathlib import Path
import json

EXPERTS = frozenset(("WIFI", "BLUETOOTH", "DISPLAY", "SOUND", "BATTERY", "STORAGE",
                     "NOTIFICATIONS", "CALCULATOR", "SETTINGS"))
SCORES = ("8", "9")
MAX_INPUT = 16 * 1024


def unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate input field")
        result[key] = value
    return result


def counts(expert_scores):
    if not isinstance(expert_scores, dict) or set(expert_scores) != set(SCORES):
        raise ValueError("Expected two confidence bands for every included expert")
    result = {}
    for score, item in expert_scores.items():
        if not isinstance(item, dict) or set(item) != {"accepted", "declined"}:
            raise ValueError("Expected accepted and declined aggregate counts")
        pair = (item["accepted"], item["declined"])
        if not all(type(n) is int and 0 <= n <= 1_000_000 for n in pair):
            raise ValueError("Invalid aggregate count")
        result[score] = pair
    return result


def supports_raising_threshold(scores):
    accepted8, declined8 = scores["8"]
    accepted9, declined9 = scores["9"]
    accepted = accepted8 + accepted9
    total = accepted + declined8 + declined9
    retained = accepted9 + declined9
    if total < 100 or retained < 50 or accepted == 0:
        return False
    before = Fraction(accepted, total)
    after = Fraction(accepted9, retained)
    return after - before >= Fraction(3, 100) and Fraction(accepted9, accepted) >= Fraction(85, 100)


def calibrate(data):
    if not isinstance(data, dict) or set(data) != {"schema", "train", "holdout"}:
        raise ValueError("Invalid feedback format")
    if type(data["schema"]) is not int or data["schema"] != 1:
        raise ValueError("Invalid feedback format")
    train, holdout = data["train"], data["holdout"]
    if (not isinstance(train, dict) or not isinstance(holdout, dict) or set(train) != set(holdout)
            or not set(train) <= EXPERTS):
        raise ValueError("Expected the same supported experts in each split")
    candidate = {}
    for expert in sorted(train):
        training = counts(train[expert])
        validation = counts(holdout[expert])
        if supports_raising_threshold(training) and supports_raising_threshold(validation):
            candidate[expert] = 9
    return {"schema": 1, "status": "review_candidate", "minimum_score_overrides": candidate}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("feedback", type=Path)
    args = parser.parse_args()
    try:
        with args.feedback.open("rb") as aggregate:
            raw = aggregate.read(MAX_INPUT + 1)
        if len(raw) > MAX_INPUT:
            raise ValueError("Aggregate feedback exceeds the input limit")
        result = calibrate(json.loads(raw, object_pairs_hook=unique))
    except (ValueError, OSError, RecursionError) as error:
        parser.exit(1, f"Invalid aggregate feedback: {error}\n")
    print(json.dumps(result, sort_keys=True))


if __name__ == "__main__":
    main()
