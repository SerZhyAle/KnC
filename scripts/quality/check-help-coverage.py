"""Compare client source surfaces to the contextual help map.

Exit 0: every row is valid and no pending conformance findings.
Exit 1: a coverage defect, or a pending finding in --release mode.
Exit 2: a required inventory input could not be read.
Exit 3: inventory passes, with known conformance findings.
"""

import argparse
from collections import Counter
from html.parser import HTMLParser
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[2]
MAP = ROOT / "assets/help/help-map.json"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


class WebSurfaces(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self.ids: list[str] = []
        self.active: list[str] = []
        self.anchors: dict[str, Counter[str]] = {}
        self.help_keys: set[str] = set()
        self.unexplained: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attributes = dict(attrs)
        if tag in {"main", "dialog"}:
            self.ids.append(attributes.get("id") or f"unnamed-{tag}")
            self.active.append(f"web.{self.ids[-1]}")
        if self.active and (anchor := attributes.get("data-help-anchor")):
            surface = self.active[-1]
            self.anchors.setdefault(surface, Counter())[anchor] += 1
            if not attributes.get("data-help-text"):
                self.unexplained.append(f"{surface}#{anchor}")
            self.help_keys.update(
                key for name in ("data-help-text", "data-help-label", "data-help-disabled")
                if (key := attributes.get(name))
            )

    def handle_endtag(self, tag: str) -> None:
        if tag in {"main", "dialog"} and self.active:
            self.active.pop()


def sources(web: WebSurfaces) -> list[str]:
    android = ROOT / "android/src/main"
    manifest = ET.parse(android / "AndroidManifest.xml")
    android_ids = [
        node.attrib[f"{ANDROID_NS}name"].rsplit(".", 1)[-1]
        for node in manifest.findall("./application/activity")
    ]
    for path in (android / "kotlin").rglob("*.kt"):
        text = path.read_text(encoding="utf-8")
        if "MaterialAlertDialogBuilder(" in text:
            android_ids.extend(re.findall(r"\.set(?:Help)?Title\(\s*(?:ContentR|R)\.string\.(\w+)", text))

    wear = ROOT / "wear/src/main/kotlin/com/sza/knc/wear"
    navigation = (wear / "WearMainActivity.kt").read_text(encoding="utf-8")
    routes = dict(re.findall(r'const val (ROUTE_\w+) = "([^"]+)"', navigation))
    wear_ids = [routes.get(route, route) for route in re.findall(r"\bcomposable\((ROUTE_\w+)\)", navigation)]
    wear_menu = (wear / "ui/game/WearGameMenuOverlay.kt").read_text(encoding="utf-8")
    wear_ids.extend(dict.fromkeys(re.findall(r"^\s*WearMenuPage\.(\w+) -> \w+Page\(", wear_menu, re.MULTILINE)))

    desktop = ROOT / "desktop/src/main/kotlin/com/sza/knc/desktop"
    desktop_ids = []
    for path in (desktop / "ui").glob("*.kt"):
        text = path.read_text(encoding="utf-8")
        desktop_ids.extend(re.findall(
            r"^(?:(?:internal|private) )?fun (?:ApplicationScope\.)?(Desktop\w+(?:Dialog|Window))\(",
            text,
            re.MULTILINE,
        ))
        desktop_ids.extend(re.findall(r"\bDropdownMenu\(expanded = (\w+)", text))
        desktop_ids.extend(re.findall(r"\b(JFileChooser)\(", text))
    preferences = (desktop / "game/DesktopPreferences.kt").read_text(encoding="utf-8")
    match = re.search(r"enum class DesktopSettingsPage[^\{]+\{([\s\S]*?);", preferences)
    if match is None:
        raise ValueError("Desktop settings page declaration is missing")
    desktop_ids.extend(f"settings.{entry}" for entry in re.findall(r'\b[A-Z]+\("([^"]+)"\)', match[1]))

    return [
        f"{platform}.{surface}"
        for platform, ids in (("android", android_ids), ("wear", wear_ids), ("desktop", desktop_ids), ("web", web.ids))
        for surface in ids
    ]


def extract_calls(text: str, fn_name: str) -> list[str]:
    calls: list[str] = []
    token = f"{fn_name}("
    pos = 0
    while True:
        start = text.find(token, pos)
        if start < 0:
            break
        depth = 0
        idx = start + len(fn_name)
        in_string = False
        escaped = False
        while idx < len(text):
            ch = text[idx]
            if in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
            else:
                if ch == '"':
                    in_string = True
                elif ch == "(":
                    depth += 1
                elif ch == ")":
                    depth -= 1
                    if depth == 0:
                        calls.append(text[start:idx + 1])
                        break
            idx += 1
        pos = idx + 1
    return calls


def diff_anchors(surface: str, mapped_list: list[str], declared: Counter[str]) -> list[str]:
    mapped = Counter(mapped_list)
    errors = [f"{surface}#{anchor}: absent or duplicated in the help map" for anchor in declared - mapped]
    errors.extend(f"{surface}#{anchor}: absent or duplicated in the source" for anchor in mapped - declared)
    return errors


def load_android_strings(res_dir: Path) -> dict[str, dict[str, str]]:
    tables: dict[str, dict[str, str]] = {}
    for variant, folder in (("en", "values"), ("ru", "values-ru"), ("uk", "values-uk")):
        tree = ET.parse(res_dir / folder / "strings.xml")
        tables[variant] = {
            el.attrib["name"]: (el.text or "").strip()
            for el in tree.findall("string")
            if "name" in el.attrib
        }
    return tables


def desktop_help_errors(rows: list[dict]) -> list[str]:
    errors: list[str] = []
    ui_dir = ROOT / "desktop/src/main/kotlin/com/sza/knc/desktop/ui"
    row_by_id = {row["id"]: row for row in rows}

    game_text = (ui_dir / "DesktopGameWindow.kt").read_text(encoding="utf-8")
    game_anchors: Counter[str] = Counter()
    for call in extract_calls(game_text, "desktopHelpAnchor"):
        match = re.search(r'\bid\s*=\s*"([^"]+)"', call)
        if match:
            game_anchors[match[1]] += 1
    errors.extend(diff_anchors("desktop.DesktopGameWindow", row_by_id["desktop.DesktopGameWindow"].get("anchors", []), game_anchors))

    settings_text = (ui_dir / "DesktopSettingsWindow.kt").read_text(encoding="utf-8")
    settings_anchors: Counter[str] = Counter()
    for nav_anchor in re.findall(r'Triple\("(nav-[a-z0-9-]+)"', settings_text):
        settings_anchors[nav_anchor] += 1
    for call in extract_calls(settings_text, "desktopHelpAnchor"):
        match = re.search(r'\bid\s*=\s*"([^"]+)"', call)
        if match:
            settings_anchors[match[1]] += 1
    errors.extend(diff_anchors("desktop.DesktopSettingsWindow", row_by_id["desktop.DesktopSettingsWindow"].get("anchors", []), settings_anchors))

    dialogs_text = (ui_dir / "DesktopDialogs.kt").read_text(encoding="utf-8")
    diag_anchors: Counter[str] = Counter()
    for call in extract_calls(dialogs_text, "desktopHelpAnchor"):
        match = re.search(r'\bid\s*=\s*"([^"]+)"', call)
        if match:
            diag_anchors[match[1]] += 1
    errors.extend(diff_anchors("desktop.DesktopDiagnosticsDialog", row_by_id["desktop.DesktopDiagnosticsDialog"].get("anchors", []), diag_anchors))

    desktop_strings = (ui_dir / "DesktopStrings.kt").read_text(encoding="utf-8")
    tables: dict[str, dict[str, str]] = {}
    for locale in ("EN", "RU", "UK"):
        table = re.search(rf"val {locale}: Map<String, String> = mapOf\(([\s\S]*?)^        \)", desktop_strings, re.MULTILINE)
        if table is None:
            errors.append(f"desktop.{locale}: missing string table")
            continue
        pairs = re.findall(r'^\s*"([^"]+)" to ([\s\S]*?),\s*$', table[1], re.MULTILINE)
        tables[locale] = {k: v.strip() for k, v in pairs}
    if len(tables) == 3:
        base_keys = set(tables["EN"])
        for locale in ("RU", "UK"):
            for missing in sorted(base_keys - set(tables[locale])):
                errors.append(f"desktop.{locale}: missing string key {missing}")
        used_keys = set(re.findall(r'strings\["(help_[^"]+|diag_help_[^"]+)"\]', game_text + settings_text + dialogs_text))
        used_keys.update(re.findall(r'"(help_settings_nav_[^"]+)"', settings_text))
        for locale, entries in tables.items():
            for key in sorted(used_keys):
                if not entries.get(key):
                    errors.append(f"desktop.{locale}: missing or empty help key {key}")
    return errors


def android_help_errors(rows: list[dict], content: dict) -> list[str]:
    errors: list[str] = []
    android_root = ROOT / "android/src/main"
    row_by_id = {row["id"]: row for row in rows}
    main_text = (android_root / "kotlin/com/sza/knc/android/MainActivity.kt").read_text(encoding="utf-8")
    about_all = (android_root / "kotlin/com/sza/knc/android/ui/game/GameAboutActivity.kt").read_text(encoding="utf-8")
    overlay_text = (android_root / "kotlin/com/sza/knc/android/ui/game/helpers/HelpLayerOverlay.kt").read_text(encoding="utf-8")

    diag_marker = "private fun openDiagnosticsPreview"
    about_marker = "private fun openAboutHelpLayer"
    diag_start = about_all.find(diag_marker)
    about_start = about_all.find(about_marker)
    if diag_start < 0 or about_start < 0:
        errors.append("android.GameAboutActivity: missing help layer builder functions")
        return errors

    diag_text = about_all[diag_start:about_start]
    about_text = about_all[about_start:]

    main_calls = extract_calls(main_text, "HelpLayerItem")
    about_calls = extract_calls(about_text, "HelpLayerItem")
    diag_calls = extract_calls(diag_text, "HelpLayerItem")

    def count_anchors(calls: list[str]) -> Counter[str]:
        found: Counter[str] = Counter()
        for call in calls:
            match = re.search(r'\banchor\s*=\s*"([^"]+)"', call)
            if match:
                found[match[1]] += 1
        return found

    errors.extend(diff_anchors("android.MainActivity", row_by_id["android.MainActivity"].get("anchors", []), count_anchors(main_calls)))
    errors.extend(diff_anchors("android.GameAboutActivity", row_by_id["android.GameAboutActivity"].get("anchors", []), count_anchors(about_calls)))
    errors.extend(diff_anchors("android.diag_title", row_by_id["android.diag_title"].get("anchors", []), count_anchors(diag_calls)))

    android_tables = load_android_strings(android_root / "res")
    help_calls_text = "\n".join(main_calls + about_calls + diag_calls) + "\n" + overlay_text
    r_keys = set(re.findall(r'\bR\.string\.(\w+)', help_calls_text))
    for key in sorted(r_keys):
        for locale, entries in android_tables.items():
            if not entries.get(key):
                errors.append(f"android.{locale}: missing help string {key}")

    locales = {locale["code"] for locale in content["locales"]}
    shared = content["strings"]
    for key in sorted(set(re.findall(r'\bContentR\.string\.(\w+)', help_calls_text))):
        if any(not shared.get(key, {}).get(locale, "").strip() for locale in locales):
            errors.append(f"android.{key}: missing shared help text in the content locale catalog")
    return errors


def wear_help_errors(rows: list[dict]) -> list[str]:
    errors: list[str] = []
    wear_root = ROOT / "wear/src/main"
    row_by_id = {row["id"]: row for row in rows}
    rules_text = (wear_root / "kotlin/com/sza/knc/wear/ui/game/WearGameRulesScreen.kt").read_text(encoding="utf-8")

    game_block = re.search(r'WEAR_GAME_CONTROL_TOPICS\s*=\s*listOf\(([\s\S]*?)\)', rules_text)
    about_block = re.search(r'WEAR_ABOUT_TOPICS\s*=\s*listOf\(([\s\S]*?)\)', rules_text)
    if game_block is None or about_block is None:
        return ["wear: missing WEAR_GAME_CONTROL_TOPICS or WEAR_ABOUT_TOPICS declarations"]

    game_pairs = re.findall(r'"([^"]+)"\s*to\s*R\.string\.(\w+)', game_block[1])
    about_pairs = re.findall(r'"([^"]+)"\s*to\s*R\.string\.(\w+)', about_block[1])

    wear_game_anchors = Counter(anchor for anchor, _ in game_pairs)
    for branch in re.findall(r'target\.anchor\s*==\s*"([^"]+)"', rules_text):
        wear_game_anchors[branch] += 1
    wear_about_anchors = Counter(anchor for anchor, _ in about_pairs)

    errors.extend(diff_anchors("wear.game", row_by_id["wear.game"].get("anchors", []), wear_game_anchors))
    errors.extend(diff_anchors("wear.game_about", row_by_id["wear.game_about"].get("anchors", []), wear_about_anchors))

    wear_tables = load_android_strings(wear_root / "res")
    r_keys = {key for _, key in game_pairs + about_pairs}
    r_keys.update(re.findall(r'\bR\.string\.(\w+)', rules_text))
    for key in sorted(r_keys):
        for locale, entries in wear_tables.items():
            if not entries.get(key):
                errors.append(f"wear.{locale}: missing help string {key}")
    return errors


def web_help_errors(web: WebSurfaces, rows: list[dict], content: dict) -> list[str]:
    errors = [f"{anchor}: missing help explanation" for anchor in web.unexplained]
    for row in rows:
        surface = row["id"]
        if not surface.startswith("web."):
            continue
        mapped = Counter(row.get("anchors", []))
        declared = web.anchors.get(surface, Counter())
        errors.extend(f"{surface}#{anchor}: absent or duplicated in the help map" for anchor in declared - mapped)
        errors.extend(f"{surface}#{anchor}: absent or duplicated in the markup" for anchor in mapped - declared)
    if not web.help_keys:
        return errors

    locales = {locale["code"] for locale in content["locales"]}
    shared = content["strings"]
    for key in sorted(key for key in web.help_keys if key.startswith("game_")):
        if any(not shared.get(key, {}).get(locale, "").strip() for locale in locales):
            errors.append(f"{key}: missing browser help text in the shared locale catalog")

    shell = (ROOT / "web/src/jsMain/kotlin/com/sza/knc/web/WebStrings.kt").read_text(encoding="utf-8")
    shell_keys = {key for key in web.help_keys if not key.startswith("game_")}
    for locale in ("EN", "RU", "UK"):
        table = re.search(rf"val {locale}: Map<String, String> = mapOf\(([\s\S]*?)^        \)", shell, re.MULTILINE)
        if table is None:
            errors.append(f"{locale}: missing browser string table")
            continue
        localized = set(re.findall(r'^\s*"([^"]+)" to "[^"\n]', table[1], re.MULTILINE))
        errors.extend(f"{locale}: missing browser help text {key}" for key in sorted(shell_keys - localized))
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--map", type=Path, default=MAP)
    parser.add_argument("--release", action="store_true")
    args = parser.parse_args()
    print("subject = KnC Help coverage for Android, Wear OS, Windows and Web")
    try:
        data = json.loads(args.map.read_text(encoding="utf-8"))
        content = json.loads((ROOT / "content/strings/strings.json").read_text(encoding="utf-8"))
        web = WebSurfaces()
        web.feed((ROOT / "web/src/jsMain/resources/index.html").read_text(encoding="utf-8"))
        declared = Counter(sources(web))
        rows = data["surfaces"]
        mapped = Counter(row["id"] for row in rows)
        mapped.update(page["id"] for row in rows for page in row.get("pages", []))
        help_rows = {row["id"]: row for row in rows if row["form"] in {"layer", "page", "both"}}
        pending = []
        errors = []
        if data["schemaVersion"] != 1:
            errors.append("unsupported help map schema version")
        for surface, count in (declared - mapped).items():
            errors.append(f"{surface}: {count} declaration(s) missing from the map")
        for surface, count in (mapped - declared).items():
            errors.append(f"{surface}: {count} map row(s) without a matching declaration")
        for surface, count in mapped.items():
            if count > 1:
                errors.append(f"{surface}: duplicate map id")
        for row in rows:
            surface = row["id"]
            form = row["form"]
            if not row.get("name"):
                errors.append(f"{surface}: missing UI name")
            if form in {"none", "inherit"} and not row.get("reason"):
                errors.append(f"{surface}: {form} requires a reason")
            anchors = row.get("anchors", [])
            if not isinstance(anchors, list) or any(
                not isinstance(anchor, str) or not re.fullmatch(r"[a-z0-9][a-z0-9-]*", anchor)
                for anchor in anchors
            ) or len(anchors) != len(set(anchors)):
                errors.append(f"{surface}: malformed or duplicate help anchors")
            if form == "inherit":
                parent = help_rows.get(row.get("parent"))
                if parent is None:
                    errors.append(f"{surface}: parent has no help target")
                elif row.get("anchor") and row["anchor"] not in parent.get("anchors", []):
                    errors.append(f"{surface}: parent has no anchor {row['anchor']}")
            if form in {"layer", "page", "both"} and not row.get("help"):
                errors.append(f"{surface}: {form} requires a help id")
            if form not in {"none", "inherit", "layer", "page", "both"}:
                errors.append(f"{surface}: unknown form {form}")
            if row.get("pending"):
                pending.append(f"{surface}: {row['pending']}")
            for page in row.get("pages", []):
                if not page.get("anchor") or not page.get("name"):
                    errors.append(f"{page['id']}: settings page needs a name and a help anchor")
        if not errors:
            errors.extend(web_help_errors(web, rows, content))
            errors.extend(desktop_help_errors(rows))
            errors.extend(android_help_errors(rows, content))
            errors.extend(wear_help_errors(rows))
    except (OSError, KeyError, ValueError, TypeError, ET.ParseError) as error:
        print(f"check-help-coverage: COULD NOT VERIFY ({error})")
        return 2
    for error in errors:
        print(f"FAIL: {error}")
    for finding in pending:
        print(f"PENDING: {finding}")
    if errors or (args.release and pending):
        print(f"check-help-coverage: FAIL ({len(errors)} coverage defects, {len(pending)} conformance findings)")
        return 1
    if pending:
        print(f"check-help-coverage: PASS WITH ADVISORIES ({len(declared)} surfaces, {len(pending)} conformance findings)")
        return 3
    print(f"check-help-coverage: PASS ({len(declared)} surfaces)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
