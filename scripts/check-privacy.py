"""Check publishable source files without printing private values."""
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run(*arguments):
    return subprocess.run(arguments, check=False, cwd=ROOT, capture_output=True, text=True)


def find_gitleaks():
    found = shutil.which("gitleaks")
    if found:
        return found
    for candidate in (Path("/usr/local/bin/gitleaks"), Path.home() / ".local" / "bin" / "gitleaks"):
        if candidate.is_file():
            return str(candidate)
    return None


def main():
    scanner = find_gitleaks()
    files = run("git", "ls-files", "--cached", "--others", "--exclude-standard", "-z")
    if files.returncode:
        print("The Git file list could not be read.")
        return 1
    paths = sorted(set(files.stdout.split("\0")) - {""})
    failures = []
    sensitive = re.compile(r"(^|/)(config\.json|\.env|adbkey(?:\.pub)?|[^/]*\.(?:jks|keystore|pem|key|apk|aab|log))$", re.IGNORECASE)
    private_address = re.compile(
        r"\b(?:"
        r"192\.168\.\d{1,3}\.\d{1,3}"
        r"|10\.\d{1,3}\.\d{1,3}\.\d{1,3}"
        r"|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}"
        r"|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3}"
        r")\b"
    )
    home_path = re.compile(r"(?<![A-Za-z0-9_.-])(?:[A-Za-z]:[/\\]{1,2}Users[/\\]{1,2}|/Users/|/home/|/root/)")
    personal_email = re.compile(
        r"\b[A-Za-z0-9._%+-]+@(?:gmail\.com|googlemail\.com|yahoo\.(?:com|de)|gmx\.(?:de|net)|web\.de|outlook\.com|hotmail\.com)\b",
        re.IGNORECASE,
    )
    personal_domain = re.compile(r"fabiseitz\.de", re.IGNORECASE)
    allowed_package_id = re.compile(r"de\.fabiseitz\.launcher", re.IGNORECASE)
    personal_tokens = re.compile(
        r"(?:649657901|\bzorneding\b|\bebersberg\b|\bstarnberg\b|\bottobrunn\b"
        r"|007007427c18|yeelink_bslamp2_22e2|/opt/docker/stacks/jarvis)",
        re.IGNORECASE,
    )
    scan_exts = {".kt", ".kts", ".md", ".json", ".xml", ".yml", ".yaml", ".properties", ".py", ".mjs", ".js", ".ts", ".tsx"}
    with tempfile.TemporaryDirectory(prefix="flick-privacy-") as temporary:
        target = Path(temporary)
        for name in paths:
            source = ROOT / name
            if not source.is_file():
                continue
            if sensitive.search(name) and name not in {".impeccable/config.json", ".impeccable/live/config.json"}:
                failures.append(f"Private or generated file: {name}")
            destination = target / name
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source, destination)
            if source.suffix in scan_exts:
                value = source.read_text(encoding="utf-8", errors="replace")
                # Scanner rules are literal patterns; do not scan this file against itself.
                if source != Path(__file__).resolve():
                    is_unit_test = "/test/" in name or "/tests/" in name or "/__tests__/" in name
                    if (not is_unit_test and private_address.search(value)) or home_path.search(value):
                        failures.append(f"Private address, Tailscale IP, or home path: {name}")
                    if personal_email.search(value):
                        failures.append(f"Personal email address: {name}")
                    if not is_unit_test:
                        scrubbed = allowed_package_id.sub("", value)
                        if personal_domain.search(scrubbed):
                            failures.append(f"Personal domain reference: {name}")
                        if personal_tokens.search(value):
                            failures.append(f"Personal token/location/hardware/stack path: {name}")
        if scanner:
            result = subprocess.run([scanner, "dir", ".", "--no-banner", "--redact", "--log-level", "error"], check=False, cwd=str(target), capture_output=True)
            if result.returncode:
                failures.append("Gitleaks reported a source finding; inspect its redacted output locally.")
        else:
            import os

            msg = "Gitleaks not found in PATH, /usr/local/bin, or ~/.local/bin; pattern checks completed above."
            if os.environ.get("CI", "").lower() in {"1", "true"}:
                failures.append(msg)
            else:
                print(f"WARN: {msg}")
    if scanner and run("git", "rev-parse", "--verify", "HEAD").returncode == 0:
        result = run(scanner, "git", ".", "--log-opts=HEAD", "--no-banner", "--redact", "--log-level", "error")
        if result.returncode:
            failures.append("Gitleaks reported a finding in the published branch history.")
    for failure in failures:
        print(failure)
    print(f"Privacy check: {len(paths)} source files, {len(failures)} findings.")
    return bool(failures)


if __name__ == "__main__":
    sys.exit(main())
