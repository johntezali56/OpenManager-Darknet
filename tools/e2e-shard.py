#!/usr/bin/env python3
"""Splits tools/remote-terminal-e2e.sh into parts that run on separate emulators at once.

The checks are the same, only spread out: every part gets the script's set-up (install, start),
every helper function and global defined anywhere in the script, one run of consecutive sections,
and the final crash audit. Together the parts hold every section exactly once (checked here).

    python3 tools/e2e-shard.py tools/remote-terminal-e2e.sh 2 > /tmp/part2.sh
    python3 tools/e2e-shard.py tools/remote-terminal-e2e.sh --check
"""
import re
import sys

# The first section of each part, in order (part 1 starts at the first section). Balanced by
# the time each section took on the CI emulator (about 14 minutes each).
PART_STARTS = [
    None,
    '=== PDF received from another app',
    '=== File names: 2 lines by default',
]
FINAL = '=== Crash audit'

# Sections that run in another part than their range says, at the end of that part (in script
# order): the ones that list the test videos go to part 1, the only part that installs ffmpeg
# and makes them (apt took 21 minutes once on a part that needed it just for these two).
MOVED = {
    '=== Ultra RAM: thumbnails can be turned on': 1,
    '=== Gallery view for one folder': 1,
    # Part 3 ran past its 45 minutes with them (the classic extractor's 5,000-file runs).
    '=== System file picker: tapping OpenManager': 1,
    '=== Native extractor': 2,
    '=== Create archive: compression levels': 1,
    '=== MDict dictionaries': 1,
    # Part 3 ran into its time limit in the monkey with it (3.1.2).
    '=== Native folder walk': 2,
    '=== Apktool: decompile': 2,
    '=== Hidden files are drawn faded': 2,
    # Needs the test clips (made only on part 1).
    '=== Vault: hidden entries': 1,
    '=== Video thumbnails on disk outside Ultra RAM': 1,
    '=== Vault: the thumbnail is the frame at 60 s': 1,
    '=== Text editor: floating menu': 2,
    '=== Monkey: 4,000 random taps': 3,
    # Part 3 runs longest (47 of its 70 minutes in 3.6.10): the two panel sections go to part 2.
    '=== Each panel keeps its own sort order': 2,
    '=== Resize the panels with the handle': 2,
}

HEADER = re.compile(r'^log "=== ')
FUNC = re.compile(r'^[A-Za-z_][A-Za-z0-9_]*\(\) *\{')
GLOBAL = re.compile(r'^[A-Z][A-Z_0-9]*=')


def split(lines):
    headers = [i for i, l in enumerate(lines) if HEADER.match(l)]
    if not headers:
        sys.exit('no sections found')
    final = next((i for i in headers if FINAL in lines[i]), None)
    if final is None:
        sys.exit('no crash audit section')
    starts = [headers[0]]
    for title in PART_STARTS[1:]:
        found = [i for i in headers if title in lines[i]]
        if len(found) != 1:
            sys.exit('part start not found exactly once: ' + title)
        starts.append(found[0])
    if starts != sorted(starts) or starts[-1] >= final:
        sys.exit('part starts out of order')
    bounds = starts + [final]
    parts = [lines[bounds[k]:bounds[k + 1]] for k in range(len(starts))]
    # Cut the moved sections out of their range and append them to their part.
    for title, target in MOVED.items():
        found = [i for i in headers if title in lines[i]]
        if len(found) != 1:
            sys.exit('moved section not found exactly once: ' + title)
        begin = found[0]
        end = min([h for h in headers if h > begin] + [final])
        source = max(k for k in range(len(starts)) if bounds[k] <= begin)
        offset = bounds[source]
        block = parts[source][begin - offset:end - offset]
        if source == target - 1:
            continue
        parts[source] = parts[source][:begin - offset] + [None] * (end - begin) + parts[source][end - offset:]
        parts[target - 1] = parts[target - 1] + block
    parts = [[l for l in p if l is not None] for p in parts]
    return headers, headers[0], final, parts


def helpers(lines, first):
    """Every function and UPPER_CASE global defined after the set-up, in script order."""
    out = []
    i = first
    while i < len(lines):
        line = lines[i]
        if FUNC.match(line):
            if line.rstrip().endswith('}') and line.count('{') == line.count('}'):
                out.append(line)
            else:
                j = i + 1
                while j < len(lines) and lines[j].rstrip() != '}':
                    j += 1
                out.extend(lines[i:j + 1])
                i = j
        elif GLOBAL.match(line):
            out.append(line)
        i += 1
    return out


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    lines = open(sys.argv[1], encoding='utf-8').read().split('\n')
    headers, first, final, parts = split(lines)
    if sys.argv[2] == '--check':
        counted = sum(sum(1 for l in p if HEADER.match(l)) for p in parts) + 1
        if counted != len(headers):
            sys.exit('parts hold %d sections, the script has %d' % (counted, len(headers)))
        for k, p in enumerate(parts, 1):
            print('part %d: %d sections' % (k, sum(1 for l in p if HEADER.match(l))))
        return
    part = int(sys.argv[2])
    if not 1 <= part <= len(parts):
        sys.exit('part must be 1..%d' % len(parts))
    out = lines[:first]
    out.append('# ---- helpers and globals of the whole script (e2e-shard.py) ----')
    out.extend(helpers(lines, first))
    out.append('log "      E2E part %d of %d"' % (part, len(parts)))
    out.extend(parts[part - 1])
    out.extend(lines[final:])
    sys.stdout.write('\n'.join(out))


if __name__ == '__main__':
    main()
