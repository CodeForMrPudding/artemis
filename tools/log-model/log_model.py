"""Checks the rule of DES-005 that tells an interrupted write from damage (CR-002).

It builds the newest log file with three groups of entries, then tries every combination of
synced groups, written groups, recorded synced positions and sectors that a power loss left out.
In each case it also changes or clears single sectors of the synced groups. It checks that:

- no crash is taken for damage, and every synced group stays readable;
- every changed sector of a synced group is reported as damage;
- a synced group that is missing is reported as damage when a later group names it as synced.

A sector is None (only zeros), ('ok', group, sector) as written, ('bad', group, sector) with the
right tag and changed content, or 'junk' with a wrong tag. Each group holds one entry, so group g
is at position g + 1.

Run: python tools/log-model/log_model.py      Exit code 0 means that no case failed.
Limits: groups of 1, 2, 3 or 9 sectors; at most 10 unsynced sectors, and 5 when one is changed too.
"""
import sys
from itertools import product

PAGE = 8  # sectors; a group starts at a new page
SIZES = (1, 2, 3, 9)


def layout(sizes):
    starts, at = [], 0
    for size in sizes:
        starts.append(at)
        at += (size + PAGE - 1) // PAGE * PAGE
    return starts, at + PAGE  # one more page stays empty


def classify(disk, sizes, synced):
    """The rule itself. Returns the report and the number of usable groups.

    sizes[g] and synced[g] come from the header of group g, so they are used only where that header is intact.
    """
    starts, total = layout(sizes)
    good = 0
    while good < len(sizes) and all(disk[starts[good] + i] == ("ok", good, i) for i in range(sizes[good])):
        good += 1
    if good == len(sizes):
        return ("intact" if all(s is None for s in disk[total - PAGE:total]) else "damaged"), good
    start = starts[good]
    rest = disk[start:total]
    if all(s is None for s in rest):
        return "intact", good
    for s in rest:
        if s is not None and (s == "junk" or s[1] < good or s[0] == "bad" and s[2] == 0):
            return "damaged", good  # wrong tag, earlier group, or a header whose checksum fails
    if all(disk[start + i] is not None for i in range(sizes[good])):
        return "damaged", good  # every sector is there, yet the group is not valid
    for later in range(good, len(sizes)):
        if disk[starts[later]] == ("ok", later, 0) and synced[later] >= good + 1:
            return "damaged", good  # a later group says that the missing entry was synced
    return "interrupted", good


def main():
    cases = failures = 0

    def fail(*what):
        nonlocal failures
        failures += 1
        print(*what)

    for sizes in product(SIZES, repeat=3):
        starts, total = layout(sizes)
        full = [None] * total
        for g, size in enumerate(sizes):
            for i in range(size):
                full[starts[g] + i] = ("ok", g, i)
        for done in range(4):  # groups 0 to done - 1 are synced
            for written in range(done, 4):
                for synced in product(range(4), repeat=3):
                    if any(synced[g] > min(done, g) for g in range(3)) or list(synced) != sorted(synced):
                        continue  # a group can only name what was synced before it was written
                    loose = [starts[g] + i for g in range(done, written) for i in range(sizes[g])]
                    if len(loose) > 10:
                        continue
                    for keep in product((False, True), repeat=len(loose)):
                        disk = [s if s is None or s[1] < written else None for s in full]
                        for kept, at in zip(keep, loose):
                            if not kept:
                                disk[at] = None
                        report, good = classify(disk, sizes, synced)
                        cases += 1
                        if report == "damaged" or good < done:
                            fail("crash taken for damage:", sizes, done, written, synced, keep)
                        if len(loose) > 5:
                            continue
                        for at in [starts[g] + i for g in range(done) for i in range(sizes[g])]:
                            group = disk[at][1]
                            for wrong in (("bad",) + disk[at][1:], "junk", None):
                                changed = list(disk)
                                changed[at] = wrong
                                report, good = classify(changed, sizes, synced)
                                cases += 1
                                named = any(synced[h] > group and changed[starts[h]] == ("ok", h, 0)
                                            for h in range(group + 1, written))
                                if (wrong is not None or named) and report != "damaged":
                                    fail("damage missed:", sizes, done, written, synced, keep, at, wrong, report)
    print(f"{cases} cases, {failures} failures")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
