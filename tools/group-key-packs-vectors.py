"""vectors/group-key-packs.json: group keys in key packs (the lead and belfry-encryption, 2026-12-26). Run from the repo: python3 tools/group-key-packs-vectors.py"""
import json
IN, OUT, HIDDEN, NOTHING, UNREAD, CUT, OTHERS = "names me", "without me", "39000 only", "nothing", "no answer", "not complete", "signed by somebody else"
FORGED, NEWER = "39000, and a list by somebody else", "older names me, newer doesn't"
def relay(**g): return {"do": "relay", "groups": g}
def pack(id, *keys): return {"do": "pack", "id": id, "keys": [{"key": k, "group": g} for k, g in keys]}
def envelope(k, g, **more): return {"do": "envelope", "key": k, "group": g, **more}
maker = {"do": "maker known"}
look, restart = {"do": "look"}, {"do": "restart"}
def then(step, held=(), aside=()): return {**step, "held": sorted(held), "aside": sorted(aside)}
def share(gives, held=(), aside=()): return {**then({"do": "share"}, held, aside), **({"gives": sorted(gives)} if gives is not None else {"try_again": True})}
def case(name, *steps, stored=None): return {"name": name, **({"stored_before": stored} if stored else {}), "steps": list(steps)}
G, K = "garden", "kitchen"
cases = [
    case("in the group: held", relay(garden=IN), then(pack("p1", ("a", G)), ["a"])),
    case("the list doesn't name me: dropped", relay(garden=OUT), then(pack("p1", ("a", G)))),
    case("the group is there, its list isn't shown to me: not a member, dropped", relay(garden=HIDDEN), then(pack("p1", ("a", G)))),
    case("nothing at all about the group: stays aside", relay(garden=NOTHING), then(pack("p1", ("a", G)), aside=["a"]), then(look, aside=["a"]), then(restart, aside=["a"]), share([], aside=["a"])),
    case("no answer: aside, nothing is said; held once the list is read", relay(garden=UNREAD), then(pack("p1", ("a", G)), aside=["a"]), then(look, aside=["a"]), then(restart, aside=["a"]), relay(garden=IN), then(look, ["a"])),
    case("an answer that names me but isn't complete: still aside", relay(garden=CUT), then(pack("p1", ("a", G)), aside=["a"]), relay(garden=OUT), then(look)),
    case("a list signed by somebody else is no list", relay(garden=OTHERS), then(pack("p1", ("a", G)), aside=["a"]), share([], aside=["a"])),
    case("the relay's 39000 and a list naming me by somebody else: not a member, dropped", relay(garden=FORGED), then(pack("p1", ("a", G)))),
    case("two lists by the relay: the newest counts", relay(garden=NEWER), then(pack("p1", ("a", G)))),
    case("each group by its own list", relay(garden=IN, kitchen=OUT), then(pack("p1", ("a", G), ("b", K), ("c", G)), ["a", "c"])),
    case("dropped is for good: the same pack isn't judged again, not after a start, not after joining", relay(garden=OUT), then(pack("p1", ("a", G))), then(restart), relay(garden=IN), then(look), then(restart)),
    case("a later join brings its own keys", relay(garden=OUT), then(pack("p1", ("a", G))), relay(garden=IN), then(envelope("b", G), ["b"]), then(restart, ["b"])),
    case("a new pack after joining is judged anew", relay(garden=OUT), then(pack("p1", ("a", G))), relay(garden=IN), then(pack("p2", ("a", G)), ["a"])),
    case("the group's own envelope: held, whatever the list says", relay(garden=OUT), then(envelope("a", G), ["a"]), then(look, ["a"]), then(restart, ["a"])),
    case("a pack first, then the envelope of the same key: held", relay(garden=NOTHING), then(pack("p1", ("a", G)), aside=["a"]), then(envelope("a", G), ["a"]), relay(garden=OUT), then(look, ["a"]), then(restart, ["a"])),
    case("an envelope first, then a pack with the same key: nothing changes", relay(garden=OUT), then(envelope("a", G), ["a"]), then(pack("p1", ("a", G)), ["a"])),
    case("dropped, then its own envelope comes: held", relay(garden=OUT), then(pack("p1", ("a", G))), then(envelope("a", G), ["a"])),
    case("its own envelope can't be judged yet (its maker's devices aren't known): aside, not dropped, then held", relay(garden=OUT), then(envelope("a", G, maker="not known yet")), then(pack("p1", ("a", G)), aside=["a"]), then(look, aside=["a"]), then(maker, ["a"]), then(look, ["a"])),
    case("removed and put back: what I held stays, nothing is judged again", relay(garden=IN), then(envelope("a", G), ["a"]), then(pack("p1", ("b", G)), ["a", "b"]), relay(garden=HIDDEN), then(look, ["a", "b"]), then(restart, ["a", "b"]), relay(garden=IN), then(look, ["a", "b"])),
    case("sharing: only groups that name me", relay(garden=IN, kitchen=OUT, attic=HIDDEN, cellar=NOTHING), then(envelope("a", G), ["a"]), then(envelope("b", K), ["a", "b"]), then(envelope("c", "attic"), ["a", "b", "c"]), then(envelope("d", "cellar"), ["a", "b", "c", "d"]), share(["a"], ["a", "b", "c", "d"])),
    case("sharing: one group without a complete answer, nothing is sent", relay(garden=IN, kitchen=UNREAD), then(envelope("a", G), ["a"]), then(envelope("b", K), ["a", "b"]), share(None, ["a", "b"]), relay(garden=IN, kitchen=NOTHING), share(["a"], ["a", "b"])),
    case("sharing never gives one set aside, and doesn't wait for its group", relay(garden=IN, kitchen=NOTHING), then(envelope("a", G), ["a"]), then(pack("p1", ("b", K)), ["a"], ["b"]), share(["a"], ["a"], ["b"])),
    case("sharing: the group of one set aside gives no answer: the others go", relay(garden=IN, kitchen=UNREAD), then(envelope("a", G), ["a"]), then(pack("p1", ("b", K)), ["a"], ["b"]), share(["a"], ["a"], ["b"])),
    case("kept by an earlier version, from a pack: judged once", relay(garden=IN, kitchen=OUT, attic=NOTHING), then(look, ["a"], ["c"]), then(restart, ["a"], ["c"]), relay(garden=OUT, kitchen=IN, attic=UNREAD), then(look, ["a"], ["c"]), then(restart, ["a"], ["c"]), stored=[{"key": "a", "group": G, "from": ["pack"]}, {"key": "b", "group": K, "from": ["pack"]}, {"key": "c", "group": "attic", "from": ["pack"]}]),
    case("kept by an earlier version, an envelope of it here too: stays", relay(garden=OUT, kitchen=OUT), then(look, ["a", "b"]), then(restart, ["a", "b"]), stored=[{"key": "a", "group": G, "from": ["pack", "envelope"]}, {"key": "b", "group": K, "from": ["envelope"]}]),
]
doc = {
    "about": [
        "Group keys in key packs (kind 8573). A pack holds only keys of groups its account is in now. A received group key that is known only from a pack is judged once, by one complete read (EOSE on the signed-in connection) of the group's 39000 and 39002, both signed by the groups relay's own key.",
        "held: used as before. aside: opens nothing, is shown nowhere, is given to nobody; no error is shown. In neither: dropped.",
        "Every step lists what is held and aside after it (missing on `relay`, which changes nothing by itself). `gives`: the group keys in the packs sent; `try_again`: nothing is sent. People keys and version-1 secrets are not in this file: they always go, unless nothing is sent.",
    ],
    "relay": {
        IN: "a complete answer: 39000 and a 39002 with my key", OUT: "a complete answer: 39000 and a 39002 without my key",
        HIDDEN: "a complete answer: the 39000, no 39002 (the relay keeps the list from who isn't in)", NOTHING: "a complete answer with nothing about the group",
        UNREAD: "no connection, or no answer", CUT: "a 39002 with my key came, but no EOSE after sign-in", OTHERS: "a complete answer: 39000 and 39002 with my key, not signed by the relay",
        FORGED: "a complete answer: the relay's 39000, and a 39002 with my key not signed by the relay", NEWER: "a complete answer: 39000 and two 39002 by the relay, the older with my key, the newer without",
    },
    "steps": {
        "relay": "from now on the groups relay answers like this (groups not named: nothing)", "pack": "a key pack arrives from my older device; the groups are read at once",
        "envelope": "the group's own envelope (8571) for this device arrives (`maker` \"not known yet\": its maker's device list can't be read so far)", "maker known": "that device list is read", "look": "the app looks again (connected, or its timer)",
        "restart": "the app starts again: what it kept is read, the packs it has are seen again, and it looks", "share": "I share earlier messages with my newer device",
        "stored_before": "what an earlier version had kept as held, before the first step; `from`: how it came",
    },
    "cases": cases,
}
with open("vectors/group-key-packs.json", "w") as f: json.dump(doc, f, ensure_ascii=False, indent=1); f.write("\n")
print(len(cases), "cases")
