import subprocess, re, sys

FORBIDDEN_PATTERNS = [
    (b"domain", rb"tunet" + rb"worker"),
    (b"email", rb"lozano" + rb"zl"),
    (b"user_path", rb"Users[\\/]ozl"),
    (b"device_sid", rb"S-1-5-21-2778" + rb"790879"),
    (b"secret_key", rb"sk-[a-zA-Z0-9_-]{20,}"),
    (b"ip_address", rb"192\.168\.68\.")
]

tracked = []
for line in subprocess.check_output(["git", "ls-files", "--stage"], text=True).splitlines():
    metadata, filepath = line.split("\t", 1)
    mode = metadata.split(" ", 1)[0]
    if mode != "160000":
        tracked.append(filepath)
violations = 0
for filepath in tracked:
    try:
        with open(filepath, "rb") as f:
            raw_bytes = f.read()
        if filepath == ".github/workflows/ci.yml":
            lines = raw_bytes.splitlines()
            in_decl_block = False
            for lineno, line in enumerate(lines, 1):
                if b"# BEGIN_SCANNER_PATTERNS" in line:
                    in_decl_block = True
                    continue
                if b"# END_SCANNER_PATTERNS" in line:
                    in_decl_block = False
                    continue
                if in_decl_block:
                    continue
                for name, pat in FORBIDDEN_PATTERNS:
                    if re.search(pat, line, re.IGNORECASE):
                        print(f"FAILED: {name.decode()} in {filepath}:L{lineno}")
                        violations += 1
        else:
            for name, pat in FORBIDDEN_PATTERNS:
                m = re.search(pat, raw_bytes, re.IGNORECASE)
                if m:
                    print(f"FAILED: {name.decode()} in {filepath} (offset {m.start()})")
                    violations += 1
    except Exception as e:
        print(f"ERROR: {filepath}: {e}")
        violations += 1

if violations > 0:
    print(f"FAILED: {violations} violation(s)")
    sys.exit(1)
print(f"PASSED: 0 violations across {len(tracked)} files.")
