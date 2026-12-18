#!/usr/bin/env python3
"""Check Android translations without starting Gradle or writing build artifacts."""

import argparse
from collections import Counter
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


LANGUAGES = ("values", "values-b+zh+Hans", "values-b+zh+Hant")
RESOURCE_TYPES = {"string", "plurals", "string-array"}
CJK = re.compile(r"[\u3400-\u9fff\uf900-\ufaff]")
FORMAT = re.compile(r"%(?:(\d+)\$)?([-#+ 0,(<]*)(?:\d+)?(?:\.\d+)?([tT])?([a-zA-Z%])")
TEMPLATE = re.compile(r"\{\{[a-zA-Z_][a-zA-Z_0-9]*\}\}")


def format_signature(text):
    """Keep argument indices/types/counts; indexed arguments may change display order."""
    result = Counter()
    next_index = previous_index = 0
    for match in FORMAT.finditer(text):
        explicit, flags, date, conversion = match.groups()
        if conversion in "%n" and date is None:
            continue
        if date is None and conversion not in "bBhHsScCdoxXeEfgGaA":
            continue
        if explicit:
            index = int(explicit)
        elif "<" in flags:
            index = previous_index
        else:
            next_index += 1
            index = next_index
        previous_index = index
        result[index, (date or "") + conversion] += 1
    return result


def resource_items(element):
    if element.tag == "string":
        return {"text": element}
    if element.tag == "plurals":
        return {item.get("quantity"): item for item in element}
    return {str(index): item for index, item in enumerate(element)}


def check_resources(root):
    errors = []
    resources = {}
    file_count = 0
    for language in LANGUAGES:
        resources[language] = {}
        directory = root / language
        if not directory.is_dir():
            errors.append(f"{directory}: resource directory is missing")
            continue
        for path in sorted(directory.glob("*.xml")):
            file_count += 1
            try:
                document = ET.parse(path)
            except ET.ParseError as error:
                errors.append(f"{path}: {error}")
                continue
            for entry in document.getroot():
                if entry.tag not in RESOURCE_TYPES:
                    continue
                name = entry.get("name")
                key = (entry.tag, name)
                where = f"{path}:{name}"
                if not name:
                    errors.append(f"{path}: {entry.tag} has no name")
                if key in resources[language]:
                    errors.append(f"{where}: duplicate {entry.tag} resource")
                resources[language][key] = (path, entry)
                if entry.tag == "plurals":
                    quantities = [item.get("quantity") for item in entry]
                    if len(quantities) != len(set(quantities)) or "other" not in quantities:
                        errors.append(f"{where}: plural quantities must be unique and include other")
                for item in resource_items(entry).values():
                    text = "".join(item.itertext())
                    if not text.strip():
                        errors.append(f"{where}: empty text")
                    if language == "values" and CJK.search(text):
                        errors.append(f"{where}: default English text contains untranslated CJK characters")

    base = resources["values"]
    for language in LANGUAGES[1:]:
        translated = resources[language]
        for key in translated.keys() - base.keys():
            errors.append(f"{translated[key][0]}:{key[1]}: no default English resource")
        for key, (path, source) in base.items():
            if source.get("translatable") == "false":
                continue
            if key not in translated:
                errors.append(f"{language}:{key[1]}: missing translation")
                continue
            target_path, target = translated[key]
            where = f"{target_path}:{key[1]}"
            if source.get("formatted", "true") != target.get("formatted", "true"):
                errors.append(f"{where}: formatted attribute differs from the default")
            source_items = resource_items(source)
            target_items = resource_items(target)
            if source.tag == "string-array" and source_items.keys() != target_items.keys():
                errors.append(f"{where}: translated array length differs from the default")
            for item_key, item in target_items.items():
                source_item = source_items.get(item_key, source_items.get("other"))
                if source_item is None:
                    errors.append(f"{where}: translated item {item_key} has no default")
                    continue
                expected = "".join(source_item.itertext())
                actual = "".join(item.itertext())
                if source.get("formatted") != "false" and format_signature(expected) != format_signature(actual):
                    errors.append(f"{where}: format argument indices, types, or occurrence counts differ")
                if Counter(TEMPLATE.findall(expected)) != Counter(TEMPLATE.findall(actual)):
                    errors.append(f"{where}: template placeholders differ from the default")
    return errors, file_count, {language: len(entries) for language, entries in resources.items()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--res", type=Path, default=Path(__file__).resolve().parents[1] / "app/src/main/res")
    arguments = parser.parse_args()
    errors, file_count, counts = check_resources(arguments.res)
    if errors:
        print("\n".join(errors), file=sys.stderr)
    print(f"i18n static check: {file_count} XML files; " + ", ".join(f"{key}={value}" for key, value in counts.items()))
    print(f"Errors: {len(errors)}. No application compilation or device rendering was performed.")
    return bool(errors)


if __name__ == "__main__":
    sys.exit(main())
