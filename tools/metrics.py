# SPDX-License-Identifier: GPL-3.0-or-later
"""OCR scoring: character accuracy from edit distance."""
import unicodedata


def normalise(text: str) -> str:
    """NFC, then trim and collapse all whitespace. Case, accents and punctuation are kept."""
    return " ".join(unicodedata.normalize("NFC", text).split())


def _edit_distance(a: str, b: str) -> int:
    # Memory grows with the shorter text only (two rows of len(shorter)+1).
    if len(a) < len(b):
        a, b = b, a
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        current = [i]
        for j, cb in enumerate(b, 1):
            current.append(min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (ca != cb)))
        previous = current
    return previous[-1]


def page_edits(expected: str, actual: str) -> tuple[int, int]:
    """Return (edit distance, expected length) after normalising. Group scores add these up."""
    exp, act = normalise(expected), normalise(actual)
    if not exp:
        raise ValueError("expected text is empty after normalising")
    return _edit_distance(exp, act), len(exp)


def character_accuracy(expected: str, actual: str) -> float:
    edits, length = page_edits(expected, actual)
    return max(0.0, 1 - edits / length)
