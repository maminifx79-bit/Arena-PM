"""Comparison only. Keep original display strings outside this module."""

import re

_TABLE = str.maketrans(
    "يكةۀ۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩\u200c-_،؟؛",
    "یکهه01234567890123456789      ",
    "ـ" + "".join(map(chr, range(0x64B, 0x660))),
)


def normalize(value: str) -> str:
    return re.sub(r"\s+", " ", value.translate(_TABLE).lower()).strip()


def key(value: str) -> str:
    return normalize(value).replace(" ", "")
