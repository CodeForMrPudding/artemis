"""Checks how members agree on a removal when the cluster records have no majority (DES-009, CR-002).

Members keep the records of one epoch and remember the highest epoch they promised. The program tries every
order of: changes by a working group, copies to other members, members that stop and return, two or three removal
requests with each promise as a step of its own, an asking node that stops halfway, and members that meet newer
records. It checks that:

- a removal that is called safe keeps every change that was confirmed before, by any group;
- no group confirms a change once one of its confirming members promised or joined a newer epoch;
- two groups never both confirm changes, except members that were removed and never heard of it (REQ-012 AC11).

Raft itself is not modelled (tools/recovery-model): a group confirms a change when a majority of its voters is
up, and the longest log of that majority is kept. Every member is whole.

Run: python tools/records-model/records_model.py            all cases
     python tools/records-model/records_model.py <case>     one case
A case named broken-... contains a deliberate mistake and passes when the program finds it. It uses one core.
"""
import sys
import time
from collections import namedtuple
from itertools import combinations


class Member(namedtuple("Member", "up promises epoch log stopped refused before")):
    """promises: all epochs that are still open, in order; refused: epochs it dropped and never takes over.
    epoch and log are those of the records; before: epoch and log under a group that has not started yet."""
    __slots__ = ()

    @property
    def promised(self):
        return max(self.promises + (self.epoch,))


# attempt: state, asking member, epoch, answers ((member, epoch, log), ...), members that promised, safe
Attempt = namedtuple("Attempt", "state by epoch answers promised safe")
# groups: ((epoch, voters, members, members that took over its records, safe), ...). It works once all have.
# confirmed: (change, epoch) in order
State = namedtuple("State", "members groups confirmed attempts stops returns made")

CASES = {  # members, voters, changes, attempts, stops, returns
    "two-members": (2, 2, 3, 3, 4, 4),
    "three-members": (3, 3, 2, 3, 4, 2),
    "three-members-two-voters": (3, 2, 2, 2, 3, 2),
    "four-members-three-voters": (4, 3, 1, 2, 3, 2),
    "broken-unstarted-group-counts": (4, 3, 1, 2, 4, 2),
    "broken-group-starts-at-once": (3, 2, 2, 2, 3, 1),
    "broken-all-promises-forgotten": (3, 2, 2, 2, 3, 1),
    "broken-promise-runs-out": (3, 2, 2, 2, 3, 1),
    "broken-old-answers-used": (3, 3, 2, 2, 3, 2),
    "broken-lower-promise-accepted": (4, 3, 1, 2, 3, 1),
}
MOST_STATES = 12_000_000
WITHOUT_LAPSES = set()  # cases in which promises never run out
OLD = (0, 0)


class Wrong(Exception):
    pass


def group(s, epoch):
    return next(g for g in s.groups if g[0] == epoch)


def can_confirm(m, epoch):
    return m.up and not m.stopped and m.epoch == epoch and m.promised <= epoch


def put(s, i, **fields):
    members = list(s.members)
    members[i] = members[i]._replace(**fields)
    return s._replace(members=tuple(members))


def set_attempt(s, i, attempt):
    attempts = list(s.attempts)
    attempts[i] = attempt
    return s._replace(attempts=tuple(attempts))


def active(g):
    return set(g[2]) <= set(g[3])


def confirm(s, epoch, majority, change):
    newer = [g for g in s.groups if g[0] > epoch and active(g)]
    for g in newer:
        # a newer group exists: the older one may only go on with members that it removed
        if any(i in g[2] for i in majority):
            raise Wrong(f"group {epoch} confirms with member of group {g[0]}: {majority}")
    log = max((s.members[i].log for i in majority), key=len) + (change,)
    for i in majority:
        s = put(s, i, log=log)
    if newer:  # only members that were removed and never heard of it: the gap that REQ-012 AC11 accepts
        return s._replace(made=s.made + 1)
    return s._replace(confirmed=s.confirmed + ((change, epoch),), made=s.made + 1)


def judge(s, answers):
    """Can a confirmed change be missing in all answers? True means that none can."""
    newest = max(epoch for _, epoch, _ in answers)
    voters = group(s, newest)[1]
    majority = len(voters) // 2 + 1
    if sum(1 for i, epoch, _ in answers if epoch == newest and i in voters) < len(voters) - majority + 1:
        return False
    return True


def shown(s, i, case):
    """What member i answers: the records before a group that never started."""
    m = s.members[i]
    if m.before and not active(group(s, m.epoch)) and case != "broken-unstarted-group-counts":
        return m.before
    return m.epoch, m.log


def withdraw(s, n, case):
    """The asking member never uses this epoch and tells those it reaches. Other promises stay."""
    a = s.attempts[n]
    for i, m in enumerate(s.members):
        if m.up and a.epoch in m.promises:
            left = tuple(p for p in m.promises if p != a.epoch)
            s = put(s, i, promises=() if case == "broken-all-promises-forgotten" else left)
    return set_attempt(s, n, a._replace(state="ended"))


def take_over(s, i, g, log):
    """Member i accepts the records of group g. The last one makes the group work."""
    lost = [c for c in s.members[i].log if c not in log]
    if lost:
        raise Wrong(f"{i} helped to confirm {lost} after it answered removal {g[0]}, and joins it")
    kept = tuple(p for p in s.members[i].promises if p > g[0])
    s = put(s, i, epoch=g[0], promises=kept, log=log, before=None)
    if i not in g[3] and not active(g):
        new = g[:3] + (tuple(sorted(g[3] + (i,))),) + g[4:]
        s = s._replace(groups=tuple(new if x[0] == g[0] else x for x in s.groups))
        if active(new):
            s = begin(s, new, log)
    return s


def begin(s, g, log):
    """The group works from now on, and the removal is reported as done."""
    epoch, _, members, _, safe = g
    if safe:
        # changes of groups that had removed every one of these members are the accepted gap
        for change, other in s.confirmed:
            if change not in log and any(i in group(s, other)[2] for i in members):
                raise Wrong(f"removal {epoch} was called safe and loses change {change} of group {other}")
    for other in s.groups:
        if other[0] > epoch and active(other) and any(i in other[2] for i in members):
            raise Wrong(f"group {epoch} starts after {other[0]}, which has a member of it")
    # what is missing now was given up by the operator, who confirmed the list
    kept = tuple(c for c in s.confirmed if c[0] in log or not any(i in group(s, c[1])[2] for i in members))
    return s._replace(confirmed=kept + ((log[-1], epoch),))


def steps(s, case, limits):
    count, _, changes, attempts, stops, returns = limits
    for g in s.groups:
        epoch, voters = g[:2]
        if not active(g):
            continue
        ready = [i for i in voters if can_confirm(s.members[i], epoch)]
        need = len(voters) // 2 + 1
        if s.made < changes:
            for majority in combinations(ready, need):
                yield f"group {epoch} confirms with {majority}", lambda e=epoch, q=majority: confirm(s, e, q, s.made)
        # copies to every other member of the group
        if len(ready) >= need:
            best = max((s.members[i].log for i in ready), key=len)
            for i, m in enumerate(s.members):
                if can_confirm(m, epoch) and len(m.log) < len(best):
                    yield f"{i} copies", lambda i=i, b=best: put(s, i, log=b)
            members = group(s, epoch)[2]
            for i in members:
                if i not in voters and epoch != OLD and can_confirm(s.members[i], epoch) and s.members[i].log == best:
                    groups = tuple(x[:1] + (x[1] + (i,),) + x[2:] if x[0] == epoch else x for x in s.groups)
                    yield f"{i} becomes a voter of {epoch}", lambda g=groups: s._replace(groups=g)
    for i, m in enumerate(s.members):
        if m.up and s.stops < stops:
            def stop(i=i):
                t = put(s, i, up=False)
                for n, a in enumerate(t.attempts):
                    if a.by == i and a.state != "ended":
                        t = set_attempt(t, n, a._replace(state="ended"))
                return t._replace(stops=s.stops + 1)
            yield f"{i} stops", stop
        if not m.up and s.returns < returns:
            yield f"{i} returns", lambda i=i: put(s, i, up=True)._replace(returns=s.returns + 1)
        if not m.up or m.stopped:
            continue
        for g in s.groups:  # meets a member with newer records
            if g[0] > m.epoch and g[0] >= m.promised and g[0] not in m.refused and any(o.up and o.epoch == g[0] for o in s.members):
                log = max((o.log for o in s.members if o.up and o.epoch == g[0]), key=len)
                if i in g[2]:
                    yield f"{i} takes over records {g[0]}", lambda i=i, g=g, l=log: take_over(s, i, g, l)
                elif active(g):
                    yield f"{i} learns that it was removed", lambda i=i: put(s, i, stopped=True)
        for p in (m.promises if case not in WITHOUT_LAPSES else ()):
            if not any(g[0] == p and active(g) for g in s.groups):
                refused = m.refused if case == "broken-promise-runs-out" else tuple(sorted(m.refused + (p,)))
                yield f"{i} lets promise {p} run out", lambda i=i, m=m, p=p, f=refused: put(
                    s, i, promises=tuple(x for x in m.promises if x != p), refused=f)
        if len(s.attempts) < attempts and not any(a.by == i and a.state != "ended" for a in s.attempts):
            there = [j for j, o in enumerate(s.members) if o.up and not o.stopped]
            answers = tuple((j,) + shown(s, j, case) for j in there)
            newest = max(a[1] for a in answers)
            voters = group(s, newest)[1]
            answers = tuple(a for a in answers if a[0] in group(s, newest)[2])
            works = active(group(s, newest)) and sum(1 for j in voters if can_confirm(s.members[j], newest)) > len(voters) // 2
            if not works and any(j not in there for j in group(s, newest)[2]) and i in group(s, newest)[2]:
                highest = max([s.members[j].promised[0] for j in there] + [a[1][0] for a in answers])
                epoch = (highest + 1, i + 1)
                yield f"{i} asks for {epoch}", lambda i=i, e=epoch, w=answers: s._replace(
                    attempts=s.attempts + (Attempt("asking", i, e, w, (), judge(s, w)),))
    for n, a in enumerate(s.attempts):
        if a.state != "asking":
            continue
        for j, epoch, log in a.answers:
            m = s.members[j]
            if j in a.promised:
                continue
            own = group(s, m.epoch)
            works = active(own) and sum(1 for v in own[1] if can_confirm(s.members[v], m.epoch)) > len(own[1]) // 2
            refuses = (not m.up or a.epoch in m.refused or works
                       or m.promised > a.epoch and case != "broken-lower-promise-accepted")
            changed = shown(s, j, case) != (epoch, log) and case != "broken-old-answers-used"
            if refuses or changed:
                yield f"{j} does not promise {a.epoch}", lambda n=n: withdraw(s, n, case)
            else:
                yield f"{j} promises {a.epoch}", lambda n=n, j=j, a=a: set_attempt(
                    promise(s, j, a.epoch, case), n,
                    a._replace(promised=tuple(sorted(a.promised + (j,)))))
        if len(a.promised) == len(a.answers):
            yield f"continue with {a.epoch}", lambda n=n: go_on(s, n, case)


def promise(s, j, epoch, case):
    m = s.members[j]
    s = put(s, j, promises=tuple(sorted(m.promises + (epoch,))))
    if m.before and not active(group(s, m.epoch)) and case != "broken-unstarted-group-counts":
        s = put(s, j, epoch=m.before[0], log=m.before[1], before=None)
    return s


def go_on(s, n, case):
    a = s.attempts[n]
    chosen, _, log = max(a.answers, key=lambda x: (x[1], len(x[2]), x[0]))
    m = s.members[chosen]
    if not m.up or m.stopped or (m.promised != a.epoch and case != "broken-lower-promise-accepted"):
        return withdraw(s, n, case)
    members = tuple(x[0] for x in a.answers)
    mark = f"removal {a.epoch}"
    s = put(s, chosen, epoch=a.epoch, promises=(), log=log + (mark,), before=(m.epoch, m.log))
    joined = members if case == "broken-group-starts-at-once" else (chosen,)
    new = (a.epoch, (chosen,), members, joined, a.safe)
    s = set_attempt(s, n, a._replace(state="ended"))._replace(groups=s.groups + (new,))
    return begin(s, new, log + (mark,)) if active(new) else s


def run(case):
    limits = CASES[case]
    count, voters = limits[:2]
    first = State(tuple(Member(True, (), OLD, (), False, (), None) for _ in range(count)),
                  ((OLD, tuple(range(voters)), tuple(range(count)), tuple(range(count)), False),), (), (), 0, 0, 0)
    seen, stack, began, failure = {hash(first)}, [(first, None)], time.time(), None
    while stack and failure is None:
        s, path = stack.pop()
        for name, step in steps(s, case, limits):
            try:
                after = step()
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
    passed = (failure is not None) == case.startswith("broken-")
    print(f"{'PASS' if passed else 'FAIL'} {case}: {len(seen)} states, {time.time() - began:.0f} s"
          + (f"; found: {failure[0]}" if failure else ""), flush=True)
    if failure and not passed:
        names, path = [], failure[1]
        while path:
            names.append(path[0])
            path = path[1]
        print("  " + "\n  ".join(reversed(names)))
    return passed


if __name__ == "__main__":
    chosen_cases = sys.argv[1:] or list(CASES)
    sys.exit(0 if all([run(case) for case in chosen_cases]) else 1)
