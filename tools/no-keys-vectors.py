"""vectors/no-keys.json (UI-120): no key is ever shown as text. Run from the repo: python3 tools/no-keys-vectors.py"""
import json
C = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
def poly(v):
    k = 1
    for x in v:
        t = k >> 25; k = (k & 0x1ffffff) << 5 ^ x
        for i, g in enumerate((0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)): k ^= g if (t >> i) & 1 else 0
    return k
def enc(hrp, data):
    acc = bits = 0; d = []
    for b in data:
        acc = acc << 8 | b; bits += 8
        while bits >= 5: bits -= 5; d.append(acc >> bits & 31)
    if bits: d.append(acc << (5 - bits) & 31)
    e = [ord(c) >> 5 for c in hrp] + [0] + [ord(c) & 31 for c in hrp]
    p = poly(e + d + [0] * 6) ^ 1
    return hrp + "1" + "".join(C[x] for x in d + [p >> 5 * (5 - i) & 31 for i in range(6)])
tlv = lambda t, v: bytes([t, len(v)]) + v
LINA, OTHER, EV = bytes([0x11] * 31 + [0x07]), bytes([0x22] * 31 + [0x09]), bytes([0x33] * 32)
npub, onpub = enc("npub", LINA), enc("npub", OTHER)
nprof, onprof = enc("nprofile", tlv(0, LINA) + tlv(1, b"wss://r.example")), enc("nprofile", tlv(0, OTHER))
note, nevent = enc("note", EV), enc("nevent", tlv(0, EV) + tlv(1, b"wss://r.example"))
naddr = enc("naddr", tlv(0, b"garden") + tlv(2, OTHER) + tlv(3, (30023).to_bytes(4, "big")))
nsec, hx = enc("nsec", bytes([0x44] * 32)), "ab" * 32
L = "@Lina Moreau"
addr = lambda name, a, b: {"name": name, "in": a, "out": b}
addresses = [
    addr("npub in the path", f"https://preview.belfry.example/p/{npub}", "https://preview.belfry.example/p/…"),
    addr("somebody known: in an address still cut, never a name", f"https://a.example.org/u/{npub}/posts", "https://a.example.org/u/…/posts"),
    addr("npub of somebody unknown", f"https://a.example.org/{onpub}", "https://a.example.org/…"),
    addr("with a name after it", f"https://preview.belfry.example/p/{onpub}@garden", "https://preview.belfry.example/p/…@garden"),
    addr("nprofile", f"https://a.example.org/{nprof}", "https://a.example.org/…"),
    addr("naddr", f"https://a.example.org/a/{naddr}", "https://a.example.org/a/…"),
    addr("note", f"https://a.example.org/{note}", "https://a.example.org/…"),
    addr("nevent in the query", f"https://a.example.org/x?e={nevent}&b=1", "https://a.example.org/x?e=…&b=1"),
    addr("npub after the #", f"https://a.example.org/#/u/{npub}", "https://a.example.org/#/u/…"),
    addr("64 hex characters, the ending stays", f"https://files.example.org/{hx}.jpg", "https://files.example.org/….jpg"),
    addr("64 hex characters in the query", f"https://a.example.org/m?id={hx}", "https://a.example.org/m?id=…"),
    addr("64 hex characters after the #", f"https://chat.example.org/#/c/garden/m/{hx}", "https://chat.example.org/#/c/garden/m/…"),
    addr("capitals", f"https://files.example.org/{hx.upper()}", "https://files.example.org/…"),
    addr("a key in the site's name", f"https://{onpub}.sites.example/x", "https://….sites.example/x"),
    addr("two in one address", f"https://a.example.org/{npub}/{note}", "https://a.example.org/…/…"),
    addr("nsec", f"https://a.example.org/?k={nsec}", "https://a.example.org/?k=…"),
    addr("an ordinary long address stays", "https://www.example.org/a/very/long/path/that/goes/on/and/on?with=more&and=even-more#and-a-part", "https://www.example.org/a/very/long/path/that/goes/on/and/on?with=more&and=even-more#and-a-part"),
    addr("words that only start like one stay", "https://example.org/npub1-guide/note1", "https://example.org/npub1-guide/note1"),
    addr("63 and 65 hex characters stay", f"https://example.org/{'a' * 63}/{'a' * 65}", f"https://example.org/{'a' * 63}/{'a' * 65}"),
]
def msg(name, a, b, taps=(), line=None): return {"name": name, "in": a, "out": b, "taps": list(taps), "line": b if line is None else line}
messages = [
    msg("somebody known", f"Ask {npub} about it.", f"Ask {L} about it.", [L]),
    msg("an nprofile of somebody known", f"Ask {nprof}, please", f"Ask {L}, please", [L]),
    msg("with an @ before it", f"@{npub} hello", f"{L} hello", [L]),
    msg("a mention stays a mention", f"nostr:{npub} hello", f"{L} hello", [L]),
    msg("somebody unknown", f"Ask {onpub} or {onprof}.", "Ask … or …."),
    msg("other keys", f"See {note} and {nevent} and {naddr}", "See … and … and …"),
    msg("a checksum stays as written", f"sha256 {hx}", f"sha256 {hx}"),
    msg("a secret key", f"Never post {nsec}!", "Never post …!"),
    msg("an address in a sentence", f"See https://preview.belfry.example/p/{npub}, it is new.", "See https://preview.belfry.example/p/…, it is new."),
    msg("a file's address", f"https://files.example.org/{hx}.jpg", "https://files.example.org/….jpg"),
    msg("in bold", f"**{npub}** and *{onpub}*", f"{L} and …", [L]),
    msg("in italics with underscores", f"_{npub}_ and _{onpub}_", f"{L} and …", [L]),
    msg("in bold with underscores", f"__{npub}__", L, [L]),
    msg("in a link's own words: a name is plain text there", f"[see {npub}](https://example.org/x) and [this {onpub}](https://example.org/y)", f"see {L} and this …"),
    msg("a link's own words that are an address", f"[https://example.org/{npub}](https://example.org/x)", "https://example.org/…"),
    msg("in code everything stays", f"Run `get {onpub} {hx}` now", f"Run get {onpub} {hx} now", line="Run get … " + hx + " now"),
    msg("but never a secret key", f"`export KEY={nsec}`", "export KEY=…"),
    msg("part of a word stays", "npub1-guide, my_note1, anpub1abc", "npub1-guide, my_note1, anpub1abc"),
    msg("no key at all", "The garden opens at 9. https://example.org/a", "The garden opens at 9. https://example.org/a"),
]
cards = [
    {"name": "a preview card", "title": f"Profile of {onpub}", "description": f"{npub} on the garden, sha256 {hx}", "address": f"https://a.example.org/{onpub}",
     "shown": {"title": "Profile of …", "description": f"{L} on the garden, sha256 {hx}", "address": "https://a.example.org/…"}},
]
kept = [
    {"name": "a to-do made from a message keeps the address", "in": f"Look at https://preview.belfry.example/p/{onpub}", "saved": f"Look at https://preview.belfry.example/p/{onpub}"},
    {"name": "Copy text gives the message as it was written", "in": f"{onpub} and {note}", "saved": f"{onpub} and {note}"},
]
doc = {
    "about": "UI-120: a key or an event id (npub, nprofile, naddr, nevent, note, nsec, 64 hex characters) is never shown as text. people: whom this belfry knows. "
             "addresses: what an address shows, whole, before an app's own shortening (hide first, cut afterwards). messages: in = Markdown; out = the words shown, marks gone and "
             "addresses whole; taps = the words that open a person's profile; line = the same message as a one-line text (a list, a title, a quoted message). A one-line text has no "
             "code: there only 64 hex characters stay. cards: a link's preview; its tags keep the page's words. kept: what is saved, sent or copied never changes. A nostr: reference to a "
             "channel, event or to-do is in references.json and channel-refs.json, not here. Made by belfry-android, tools/no-keys-vectors.py.",
    "people": [{"npub": npub, "pubkey": LINA.hex(), "name": "Lina Moreau"}],
    "addresses": addresses, "messages": messages, "cards": cards, "kept": kept,
}
open("vectors/no-keys.json", "w").write(json.dumps(doc, ensure_ascii=False, indent=1) + "\n")
print(len(addresses), len(messages), npub)
