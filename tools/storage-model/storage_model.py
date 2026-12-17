"""Checks how flush, compaction, split, crashes and open views work together in DES-005 (CR-002).

One shard replica with two keys: 'a' stays in the shard at a split, 'b' moves to the second shard.
The program tries every order of these steps within the limits of a case:

- a new entry in the log (put, delete, split) and applying the next entry;
- start and end of a flush and of a compaction, with entries applied in between;
- the parts of a split: flush, second replica, manifest;
- a crash, after which the log is applied again from the flushed position;
- filling the replica again from a snapshot of any position;
- opening and closing one view.

After every step it compares with a plain map that is built from the log alone:

- the manifest describes exactly its flushed position: records, number and bytes;
- the memory describes exactly the applied position, and each key is there at most once;
- an open view still shows its own position;
- the second replica is right when it is made, and is never made again once it was in use.

Run: python tools/storage-model/storage_model.py            all cases
     python tools/storage-model/storage_model.py <case>     one case
A case named broken-... contains a deliberate mistake and passes when the program finds it.
Exit code 0 means that every case passed. It uses one core.
Not covered: the order of syncs inside a step, the log itself (tools/log-model), index files, and several views.
"""
import sys
import time
from collections import namedtuple

State = namedtuple("State", "log disk second mem view crashes refills")
# disk: what the manifest says
Disk = namedtuple("Disk", "flushed count bytes low segments")          # segment: (number, rows, bits)
# mem: what the running store knows
Mem = namedtuple("Mem", "applied count bytes low tables segments flush compaction split")
# tables: ((number, ((key, position, size, gone), ...)), ...); segments: (number, rows, bits, marks)
Second = namedtuple("Second", "used")

CASES = {  # entries in the log, crashes, refills, splits, views
    "entries": (5, 1, 0, 0, 0),
    "views": (4, 1, 0, 0, 1),
    "split": (4, 1, 0, 1, 1),
    "refill": (4, 1, 1, 1, 0),
    "broken-marks-on-disk-too-early": (4, 1, 0, 0, 0),
    "broken-compaction-drops-memory-marks": (4, 1, 0, 0, 0),
    "broken-marks-lost-in-flush": (4, 0, 0, 0, 0),
    "broken-marks-lost-in-compaction": (4, 0, 0, 0, 0),
    "broken-bits-changed-under-a-view": (4, 0, 0, 0, 1),
    "broken-split-skips-flush": (3, 0, 1, 1, 0),
    "broken-view-ignores-range": (3, 0, 0, 1, 0),
    "broken-range-entry-has-effect": (4, 0, 0, 1, 0),
    "broken-second-made-again": (4, 0, 1, 1, 0),
}


MOST_STATES = 15_000_000  # about 2 GB of memory


class Wrong(Exception):
    pass


def oracle(log, upto):
    """Records of the first shard after the entries 1 to upto, and those that the split moved away."""
    records, moved, low = {}, None, False
    for position, (kind, key) in enumerate(log[:upto], 1):
        if kind == "split":
            moved = {k: v for k, v in records.items() if k == "b"}
            records = {k: v for k, v in records.items() if k == "a"}
            low = True
        elif low and key == "b":
            continue
        elif kind == "put":
            records[key] = (position, position)  # position and size
        else:
            records.pop(key, None)
    return records, moved, low


def in_range(key, low):
    return key == "a" or not low


def visible(position, low, tables, segments, case):
    found = {}
    def add(key, value):
        if key in found:
            raise Wrong(f"key {key} is there twice at position {position}")
        found[key] = value
    if case == "broken-view-ignores-range":
        low = False
    for _, entries in tables:
        for key, at, size, gone in entries:
            if in_range(key, low) and at <= position and (gone == 0 or gone > position):
                add(key, (at, size))
    for _, rows, bits, marks in segments:
        for row, (key, at, size) in enumerate(rows):
            if in_range(key, low) and row not in bits and not any(r == row and p <= position for r, p in marks):
                add(key, (at, size))
    return found


def check(s, case):
    d = s.disk
    want, _, low = oracle(s.log, d.flushed)
    have = visible(d.flushed, d.low, (), tuple(g + ((),) for g in d.segments), case)
    if have != want or d.low != low:
        raise Wrong(f"manifest at {d.flushed}: {have}, expected {want}")
    if (d.count, d.bytes) != (len(want), sum(v[1] for v in want.values())):
        raise Wrong(f"counts in the manifest at {d.flushed}: {d.count}, {d.bytes}, expected {want}")
    m = s.mem
    want, _, low = oracle(s.log, m.applied)
    have = visible(m.applied, m.low, m.tables, m.segments, case)
    if have != want or m.low != low:
        raise Wrong(f"memory at {m.applied}: {have}, expected {want}")
    if (m.count, m.bytes) != (len(want), sum(v[1] for v in want.values())):
        raise Wrong(f"counts in memory at {m.applied}: {m.count}, {m.bytes}, expected {want}")
    if s.view:
        position, low, tables, segments = s.view
        want = oracle(s.log, position)[0]
        have = visible(position, low, tables, segments, case)
        if have != want:
            raise Wrong(f"view of {position}: {have}, expected {want}")


def start(disk):
    """Memory after a start: what the manifest says, and an empty memtable."""
    return Mem(disk.flushed, disk.count, disk.bytes, disk.low, ((1, ()),),
               tuple(g + ((),) for g in disk.segments), None, None, 0)


def apply(m, position, kind, key, case):
    if not in_range(key, m.low) and case != "broken-range-entry-has-effect":
        return m._replace(applied=position)
    tables, segments, count, size = [list(t) for t in m.tables], [list(g) for g in m.segments], m.count, m.bytes
    old = None
    for t in tables:
        for i, (k, at, n, gone) in enumerate(t[1]):
            if old is None and k == key and gone == 0:
                old = n
                t[1] = t[1][:i] + ((k, at, n, position),) + t[1][i + 1:]
    for g in segments:
        for row, (k, at, n) in enumerate(g[1]):
            if old is None and k == key and row not in g[2] and not any(r == row for r, _ in g[3]):
                old = n
                g[3] = tuple(sorted(g[3] + ((row, position),)))
    if old is not None:
        count, size = count - 1, size - old
    if kind == "put":
        tables[-1][1] = tables[-1][1] + ((key, position, position, 0),)
        count, size = count + 1, size + position
    return m._replace(applied=position, count=count, bytes=size,
                      tables=tuple(map(tuple, tables)), segments=tuple(map(tuple, segments)))


def free_number(used):
    """Artemis never uses a number twice. The model does, so that equal situations are recognised as equal."""
    return next(n for n in range(1, 99) if n not in used)


def next_number(s):
    return free_number({g[0] for g in s.disk.segments + s.mem.segments})


def flush_start(s):
    m = s.mem
    number = m.tables[-1][0]
    table = (free_number({t[0] for t in m.tables}), ())
    return s._replace(mem=m._replace(flush=(m.applied, m.count, m.bytes, number), tables=m.tables + (table,)))


def flush_end(s, case):
    """The new segment holds what is not gone at position p. Later marks move to its table."""
    m = s.mem
    p, count, size, number = m.flush
    entries = next(t[1] for t in m.tables if t[0] == number)
    kept = [e for e in entries if e[3] == 0 or e[3] > p]
    new = next_number(s)
    rows = tuple(e[:3] for e in kept)
    marks = tuple((row, e[3]) for row, e in enumerate(kept) if e[3])
    if case == "broken-marks-lost-in-flush":
        marks = ()
    segments, on_disk, view = [], [], s.view
    for n, old_rows, bits, old_marks in m.segments:
        bits = bits | {r for r, at in old_marks if at <= p}
        segments.append((n, old_rows, bits, tuple(x for x in old_marks if x[1] > p)))
        on_disk.append((n, old_rows, bits))
        if view and case == "broken-bits-changed-under-a-view":
            view = view[:3] + (tuple((g[0], g[1], bits, g[3]) if g[0] == n else g for g in view[3]),)
    if rows:
        segments.append((new, rows, frozenset(), marks))
        on_disk.append((new, rows, frozenset()))
    return s._replace(disk=Disk(p, count, size, s.disk.low, tuple(on_disk)), view=view,
                      mem=m._replace(flush=None, tables=tuple(t for t in m.tables if t[0] != number),
                                     segments=tuple(segments)))


def compaction_start(s, case):
    """Reads what the manifest says now. The job notes which old row became which new one."""
    rows, origin = [], []
    for number, old_rows, bits in s.disk.segments:
        marks = next(g[3] for g in s.mem.segments if g[0] == number)
        for row, content in enumerate(old_rows):
            dropped = row in bits or not in_range(content[0], s.disk.low)
            if case == "broken-compaction-drops-memory-marks":
                dropped = dropped or any(r == row for r, _ in marks)
            if not dropped:
                rows.append(content)
                origin.append((number, row))
    sources = tuple(g[0] for g in s.disk.segments)
    return s._replace(mem=s.mem._replace(compaction=(sources, tuple(rows), tuple(origin))))


def compaction_end(s, case):
    m = s.mem
    sources, rows, origin = m.compaction
    new = next_number(s)
    disk_bits = {g[0]: g[2] for g in s.disk.segments}
    memory = {g[0]: (g[2], g[3]) for g in m.segments}
    bits = frozenset(i for i, (n, row) in enumerate(origin) if row in disk_bits[n])
    marks = tuple((i, at) for i, (n, row) in enumerate(origin) for r, at in memory[n][1] if r == row)
    if case == "broken-marks-lost-in-compaction":
        marks = ()
    if case == "broken-marks-on-disk-too-early":
        bits, marks = bits | {i for i, _ in marks}, ()
    disk = tuple(g for g in s.disk.segments if g[0] not in sources)
    segments = tuple(g for g in m.segments if g[0] not in sources)
    if rows:
        disk += ((new, rows, bits),)
        segments += ((new, rows, bits, marks),)
    return s._replace(disk=s.disk._replace(segments=disk), mem=m._replace(compaction=None, segments=segments))


def split_step(s, case):
    """Three parts, with a possible crash after each."""
    m = s.mem
    position = m.applied + 1
    if m.split == 0:  # everything before the split goes to the disk
        if not (s.second and case == "broken-split-skips-flush"):
            s = flush_end(flush_start(s), case)
        return s._replace(mem=s.mem._replace(split=1))
    if m.split == 1:  # the second replica, from the files of the first
        if s.second is None or case == "broken-second-made-again":
            if s.second and s.second.used:
                raise Wrong("the second replica was in use and is made again")
            have = {k: v for k, v in visible(s.disk.flushed, False, (), tuple(g + ((),) for g in s.disk.segments), "").items() if k == "b"}
            want = oracle(s.log, position)[1]
            if have != want:
                raise Wrong(f"second replica: {have}, expected {want}")
            s = s._replace(second=Second(False))
        return s._replace(mem=s.mem._replace(split=2))
    low = {k: v for k, v in visible(m.applied, False, m.tables, m.segments, "").items() if k == "a"}
    count, size = len(low), sum(v[1] for v in low.values())
    return s._replace(disk=s.disk._replace(flushed=position, count=count, bytes=size, low=True),
                      mem=s.mem._replace(applied=position, count=count, bytes=size, low=True, split=0))


def steps(s, case, limits):
    entries, crashes, refills, splits, views = limits
    m = s.mem
    has_split = any(kind == "split" for kind, _ in s.log)
    if len(s.log) < entries and m.applied == len(s.log):  # later entries are applied one by one anyway
        for entry in (("put", "a"), ("put", "b"), ("delete", "a"), ("delete", "b")):
            yield f"{entry[0]} {entry[1]}", lambda e=entry: s._replace(log=s.log + (e,))
        if splits and not has_split:
            yield "split arrives", lambda: s._replace(log=s.log + (("split", ""),))
    if m.applied < len(s.log):
        kind, key = s.log[m.applied]
        if kind != "split":
            yield "apply", lambda: s._replace(mem=apply(m, m.applied + 1, kind, key, case))
        elif not m.flush:
            yield "split, next part", lambda: split_step(s, case)
    if not m.flush and not m.split and m.applied > s.disk.flushed:
        yield "flush starts", lambda: flush_start(s)
    if m.flush:
        yield "flush ends", lambda: flush_end(s, case)
    waste = any(g[2] or g[3] or any(not in_range(row[0], m.low) for row in g[1]) for g in m.segments)
    if not m.compaction and (waste or len(s.disk.segments) > 1):
        yield "compaction starts", lambda: compaction_start(s, case)
    if m.compaction:
        yield "compaction ends", lambda: compaction_end(s, case)
    if views:
        if s.view is None:
            yield "view opens", lambda: s._replace(view=(m.applied, m.low, m.tables, m.segments))
        else:
            yield "view closes", lambda: s._replace(view=None)
    if s.second and not s.second.used and s.disk.low:
        yield "second replica starts", lambda: s._replace(second=Second(True))
    if s.crashes < crashes:
        yield "crash", lambda: s._replace(mem=start(s.disk), view=None, crashes=s.crashes + 1)
    if s.refills < refills:
        for position in range(len(s.log) + 1):
            records, moved, low = oracle(s.log, position)
            if moved is not None and s.second is None:
                continue  # DES-007 starts such a second replica as damaged
            rows = tuple((k,) + v for k, v in sorted(records.items()))
            disk = Disk(position, len(rows), sum(r[2] for r in rows), low, ((1, rows, frozenset()),) if rows else ())
            yield f"refill at {position}", lambda d=disk: s._replace(disk=d, mem=start(d), view=None, refills=s.refills + 1)


def run(case):
    limits = CASES[case]
    empty = Disk(0, 0, 0, False, ())
    first = State((), empty, None, start(empty), None, 0, 0)
    seen, stack, began = {hash(first)}, [(first, None)], time.time()
    failure = None
    while stack and failure is None:
        s, path = stack.pop()
        for name, step in steps(s, case, limits):
            try:
                after = step()
                check(after, case)
            except Wrong as wrong:
                failure = (str(wrong), (name, path))
                break
            key = hash(after)
            if key not in seen:
                if len(seen) == MOST_STATES:
                    print(f"FAIL {case}: more than {MOST_STATES} states, not finished")
                    return False
                seen.add(key)
                stack.append((after, (name, path)))
    broken = case.startswith("broken-")
    passed = (failure is not None) == broken
    print(f"{'PASS' if passed else 'FAIL'} {case}: {len(seen)} states, {time.time() - began:.0f} s"
          + (f"; found: {failure[0]}" if failure else ""), flush=True)
    if failure and not passed:
        names, path = [], failure[1]
        while path:
            names.append(path[0])
            path = path[1]
        print("  " + " > ".join(reversed(names)))
    return passed


if __name__ == "__main__":
    chosen = sys.argv[1:] or list(CASES)
    sys.exit(0 if all([run(case) for case in chosen]) else 1)
