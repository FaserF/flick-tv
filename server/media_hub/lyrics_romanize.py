# SPDX-License-Identifier: GPL-3.0-only
"""Zero-dependency offline phonetic romanizer for Hindi, Punjabi, Korean, Japanese kana, Cyrillic & Greek."""

from __future__ import annotations

_CYRILLIC: dict[str, str] = {
    "а": "a", "б": "b", "в": "v", "г": "g", "д": "d", "е": "e", "ё": "yo", "ж": "zh",
    "з": "z", "и": "i", "й": "y", "к": "k", "л": "l", "м": "m", "н": "n", "о": "o",
    "п": "p", "р": "r", "с": "s", "т": "t", "у": "u", "ф": "f", "х": "kh", "ц": "ts",
    "ч": "ch", "ш": "sh", "щ": "shch", "ъ": "", "ы": "y", "ь": "", "э": "e", "ю": "yu", "я": "ya",
    "і": "i", "ї": "yi", "є": "ye", "ґ": "g",
}

_GREEK: dict[str, str] = {
    "α": "a", "β": "v", "γ": "g", "δ": "d", "ε": "e", "ζ": "z", "η": "i", "θ": "th",
    "ι": "i", "κ": "k", "λ": "l", "μ": "m", "ν": "n", "ξ": "x", "ο": "o", "π": "p",
    "ρ": "r", "σ": "s", "ς": "s", "τ": "t", "υ": "y", "φ": "f", "χ": "ch", "ψ": "ps", "ω": "o",
    "ά": "a", "έ": "e", "ή": "i", "ί": "i", "ό": "o", "ύ": "y", "ώ": "o", "ϊ": "i", "ϋ": "y",
}

_DEV_VOWELS: dict[str, str] = {
    "अ": "a", "आ": "aa", "इ": "i", "ई": "ee", "उ": "u", "ऊ": "oo", "ऋ": "ri",
    "ए": "e", "ऐ": "ai", "ओ": "o", "औ": "au",
}
_DEV_MATRAS: dict[str, str] = {
    "ा": "aa", "ि": "i", "ी": "ee", "ु": "u", "ू": "oo", "ृ": "ri",
    "े": "e", "ै": "ai", "ो": "o", "ौ": "au", "ं": "n", "ँ": "n", "ः": "h",
}
_DEV_CONSONANTS: dict[str, str] = {
    "क": "k", "ख": "kh", "ग": "g", "घ": "gh", "ङ": "ng", "च": "ch", "छ": "chh", "ज": "j", "झ": "jh", "ञ": "ny",
    "ट": "t", "ठ": "th", "ड": "d", "ढ": "dh", "ण": "n", "त": "t", "थ": "th", "द": "d", "ध": "dh", "न": "n",
    "प": "p", "फ": "ph", "ब": "b", "भ": "bh", "म": "m", "य": "y", "र": "r", "ल": "l", "व": "v",
    "श": "sh", "ष": "sh", "स": "s", "ह": "h", "क़": "q", "ख़": "kh", "ग़": "gh", "ज़": "z", "फ़": "f",
}

_GUR_VOWELS: dict[str, str] = {
    "ਅ": "a", "ਆ": "aa", "ਇ": "i", "ਈ": "ee", "ਉ": "u", "ਊ": "oo", "ਏ": "e", "ਐ": "ai", "ਓ": "o", "ਔ": "au",
}
_GUR_MATRAS: dict[str, str] = {
    "ਾ": "aa", "ਿ": "i", "ੀ": "ee", "ੁ": "u", "ੂ": "oo", "ੇ": "e", "ੈ": "ai", "ੋ": "o", "ੌ": "au", "ੰ": "n", "ਂ": "n",
}
_GUR_CONSONANTS: dict[str, str] = {
    "ਕ": "k", "ਖ": "kh", "ਗ": "g", "ਘ": "gh", "ਙ": "ng", "ਚ": "ch", "ਛ": "chh", "ਜ": "j", "ਝ": "jh", "ਞ": "ny",
    "ਟ": "t", "ਠ": "th", "ਡ": "d", "ਢ": "dh", "ਣ": "n", "ਤ": "t", "ਥ": "th", "ਦ": "d", "ਧ": "dh", "ਨ": "n",
    "ਪ": "p", "ਫ": "ph", "ਬ": "b", "ਭ": "bh", "ਮ": "m", "ਯ": "y", "ਰ": "r", "ਲ": "l", "ਵ": "v", "ਸ": "s", "ਹ": "h",
}

_HANGUL_INIT = ("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
_HANGUL_MED = ("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
_HANGUL_FIN = ("", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t")

_KANA: dict[str, str] = {
    "あ": "a", "い": "i", "う": "u", "え": "e", "お": "o", "か": "ka", "き": "ki", "く": "ku", "け": "ke", "こ": "ko",
    "さ": "sa", "し": "shi", "す": "su", "せ": "se", "そ": "so", "た": "ta", "ち": "chi", "つ": "tsu", "て": "te", "と": "to",
    "な": "na", "に": "ni", "ぬ": "nu", "ね": "ne", "の": "no", "は": "ha", "ひ": "hi", "ふ": "fu", "へ": "he", "ほ": "ho",
    "ま": "ma", "み": "mi", "む": "mu", "め": "me", "も": "mo", "や": "ya", "ゆ": "yu", "よ": "yo",
    "ら": "ra", "り": "ri", "る": "ru", "れ": "re", "ろ": "ro", "わ": "wa", "を": "wo", "ん": "n",
    "が": "ga", "ぎ": "gi", "ぐ": "gu", "げ": "ge", "ご": "go", "ざ": "za", "じ": "ji", "ず": "zu", "ぜ": "ze", "ぞ": "zo",
    "だ": "da", "ぢ": "ji", "づ": "zu", "で": "de", "ど": "do", "ば": "ba", "び": "bi", "ぶ": "bu", "べ": "be", "ぼ": "bo",
    "ぱ": "pa", "ぴ": "pi", "ぷ": "pu", "ぺ": "pe", "ぽ": "po", "ゃ": "ya", "ゅ": "yu", "ょ": "yo",
    "ア": "a", "イ": "i", "ウ": "u", "エ": "e", "オ": "o", "カ": "ka", "キ": "ki", "ク": "ku", "ケ": "ke", "コ": "ko",
    "サ": "sa", "シ": "shi", "ス": "su", "セ": "se", "ソ": "so", "タ": "ta", "チ": "chi", "ツ": "tsu", "テ": "te", "ト": "to",
    "ナ": "na", "ニ": "ni", "ヌ": "nu", "ネ": "ne", "ノ": "no", "ハ": "ha", "ヒ": "hi", "フ": "fu", "ヘ": "he", "ホ": "ho",
    "マ": "ma", "ミ": "mi", "ム": "mu", "メ": "me", "モ": "mo", "ヤ": "ya", "ユ": "yu", "ヨ": "yo",
    "ラ": "ra", "リ": "ri", "ル": "ru", "レ": "re", "ロ": "ro", "ワ": "wa", "ヲ": "wo", "ン": "n",
    "ガ": "ga", "ギ": "gi", "グ": "gu", "ゲ": "ge", "ゴ": "go", "ザ": "za", "ジ": "ji", "ズ": "zu", "ゼ": "ze", "ゾ": "zo",
    "ダ": "da", "ヂ": "ji", "ヅ": "zu", "デ": "de", "ド": "do", "バ": "ba", "ビ": "bi", "ブ": "bu", "ベ": "be", "ボ": "bo",
    "パ": "pa", "ピ": "pi", "プ": "pu", "ペ": "pe", "ポ": "po", "ャ": "ya", "ュ": "yu", "ョ": "yo",
}

_SMALL_YOON = {"ゃ", "ゅ", "ょ", "ャ", "ュ", "ョ"}


def _romanize_indic(text: str, vowels: dict[str, str], matras: dict[str, str], cons: dict[str, str], virama: str) -> str:
    out: list[str] = []
    n = len(text)
    i = 0
    while i < n:
        ch = text[i]
        if ch in vowels:
            out.append(vowels[ch])
        elif ch in cons:
            out.append(cons[ch])
            nxt = text[i + 1] if i + 1 < n else ""
            if nxt == virama:
                i += 1
            elif nxt in matras:
                out.append(matras[nxt])
                i += 1
            elif nxt and nxt not in (" ", "\t", ",", ".", "!", "?", ";", ":", "\n", "-"):
                # Implicit schwa for mid-word consonants (basic schwa deletion at word end).
                out.append("a")
        elif ch in matras:
            out.append(matras[ch])
        elif ch != virama:
            out.append(ch)
        i += 1
    return "".join(out)


def romanize(text: str) -> str:
    """Return phonetic Latin romanization when non-Latin scripts are present, else empty string."""
    if not text or not any(ord(c) > 127 for c in text):
        return ""
    if any("\u0900" <= c <= "\u097f" for c in text):
        res = _romanize_indic(text, _DEV_VOWELS, _DEV_MATRAS, _DEV_CONSONANTS, "\u094d")
        return res if res != text else ""
    if any("\u0a00" <= c <= "\u0a7f" for c in text):
        res = _romanize_indic(text, _GUR_VOWELS, _GUR_MATRAS, _GUR_CONSONANTS, "\u0a4d")
        return res if res != text else ""

    out: list[str] = []
    changed = False
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        code = ord(ch)
        if 0xAC00 <= code <= 0xD7A3:
            s_idx = code - 0xAC00
            init = s_idx // 588
            med = (s_idx % 588) // 28
            fin = s_idx % 28
            out.append(_HANGUL_INIT[init] + _HANGUL_MED[med] + _HANGUL_FIN[fin])
            changed = True
        elif ch in ("っ", "ッ") and i + 1 < n and text[i + 1] in _KANA:
            nxt = _KANA[text[i + 1]]
            if nxt:
                out.append(nxt[0])
            changed = True
        elif ch == "ー" and out:
            last = out[-1]
            if last and last[-1] in "aeiou":
                out.append(last[-1])
            changed = True
        elif ch in _KANA:
            rom = _KANA[ch]
            if i + 1 < n and text[i + 1] in _SMALL_YOON and rom.endswith("i"):
                yoon = _KANA[text[i + 1]]
                out.append(rom[:-1] + yoon)
                i += 1
            else:
                out.append(rom)
            changed = True
        elif ch.lower() in _CYRILLIC:
            mapped = _CYRILLIC[ch.lower()]
            out.append(mapped.capitalize() if ch.isupper() else mapped)
            changed = True
        elif ch.lower() in _GREEK:
            mapped = _GREEK[ch.lower()]
            out.append(mapped.capitalize() if ch.isupper() else mapped)
            changed = True
        else:
            out.append(ch)
        i += 1
    return "".join(out) if changed else ""
