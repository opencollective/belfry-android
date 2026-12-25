// Writes vectors/new-device.json: what a device added since the last look writes (open-belfry/server docs/encrypted.md
// §28, 2026-12-25). Every key, nonce and date is fixed, so the file is the same on every run. The events are made by the
// web's src/core/enc/core.ts; the expectations are written by hand from the rule, never taken from an app.
//   node tools/vectors/gen-new-device.mjs <checkout of open-belfry/chat with node_modules> [folder for the bundle]
import { writeFileSync, mkdtempSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import { tmpdir } from 'node:os'
import path from 'node:path'
const chat = path.resolve(process.argv[2])
const tmp = process.argv[3] ?? mkdtempSync(path.join(tmpdir(), 'vectors-'))
const { build } = createRequire(path.join(chat, 'package.json'))('esbuild')
const out = path.join(tmp, 'core.mjs')
await build({
  stdin: { contents: "export * from './src/core/enc/core'; export { signWith } from './src/core/sealedcore'; export { getPublicKey } from 'nostr-tools'", resolveDir: chat, loader: 'ts' },
  bundle: true, platform: 'node', format: 'esm', outfile: out, logLevel: 'error',
})
const E = await import(out)

const h = (s) => createHash('sha256').update(s).digest()
const sk = (name) => new Uint8Array(h('belfry-new-device:' + name))
const hex = (u) => Buffer.from(u).toString('hex')
const pub = (name) => E.getPublicKey(sk(name))
const aux = new Uint8Array(32)
const fixed = (label, at) => ({ at, sealAt: at, oneTime: sk('once:' + label), nonce: (i) => new Uint8Array(h(`nonce:${label}:${i}`)), aux })
const signed = (name, t) => E.signWith(sk(name), t, aux)

const sam = pub('sam'), lina = pub('lina'), belfry = pub('belfry')
const phone = pub('sam-phone'), tablet = pub('sam-tablet'), laptop = pub('sam-laptop'), stranger = pub('stranger'), mine = pub('lina-phone')
const GROUP = 'pod-garden-7f3a', NOW = 5000

const list = (account, n, prev, devices, at) => signed('belfry', {
  kind: 8570, created_at: at, content: '',
  tags: [['p', account], ['n', String(n)], ...(prev ? [['prev', prev.id]] : []), ...[...devices].sort().map((d) => ['device', d])],
})
const LL = list(lina, 1, null, [mine], 900)
const S1 = list(sam, 1, null, [phone], 1000)
const S2 = list(sam, 2, S1, [phone, tablet], 3000)
const T1 = list(sam, 1, null, [phone, tablet], 1000)
const T2 = list(sam, 2, T1, [phone], 2000)
const T3 = list(sam, 3, T2, [phone, tablet], 4000)
const P2 = list(sam, 2, S1, [phone, laptop], 3050)
const P3 = list(sam, 3, P2, [phone, laptop, tablet], 3090)

// ---- what is sent ------------------------------------------------------------------------------
const withId = (kind, at, tags, content) => E.withId({ kind, pubkey: sam, created_at: at, tags, content })
const peopleKey = (label, maker, samList, devices, at) => {
  const k = E.newKey(sk('key:' + label))
  const r = E.keyRumor(pub(maker), k.k, [{ account: sam, list: samList.id }, { account: lina, list: LL.id }], at)
  const envs = E.peopleEnvelopes(sk(maker), r, [{ account: sam, devices }, { account: lina, devices: [mine] }], fixed('env:' + label, at))
  return { ...k, env: envs.find((e) => e.tags.some((t) => t[0] === 'p' && t[1] === lina)) }
}
const people = (label, key, device, at, text, to = [lina]) => {
  const r = withId(14, at, to.map((a) => ['p', a]), text)
  const e = E.peopleMessage(sk(device), r, key.K, [sam, lina], sam, fixed('msg:' + label, at)).find((m) => m.tags.some((t) => t[0] === 'p' && t[1] === lina))
  return { e, r }
}
const groupKey = (label, maker, devices, lists, at) => {
  const k = E.newKey(sk('gkey:' + label))
  const [t] = E.groupEnvelopes(sk(maker), k.k, GROUP, devices, E.listsHash([{ account: sam, id: lists.id }, { account: lina, id: LL.id }]), fixed('genv:' + label, at))
  return { ...k, env: signed('sam', t) }
}
const group = (label, key, device, at, text, h9 = GROUP) => {
  const r = withId(9, at, [['h', h9]], text)
  return { e: signed('sam', E.groupMessage(sk(device), r, key.K, GROUP, fixed('gmsg:' + label, at))), r }
}
const broken = (e) => { // the seal can't be opened with the key: nothing a list could change
  const t = { kind: e.kind, created_at: e.created_at, tags: e.tags, content: e.content.slice(0, -12) + 'AAAAAAAAAAA=' }
  return signed('sam', t)
}

const arrives = (...events) => ({ do: 'arrives', events })
const begins = { do: 'read_begins', accounts: [sam] }
const ends = (...lists) => ({ do: 'read_ends', accounts: [sam], lists })
const failed = { do: 'read_fails', accounts: [sam] }
const expect = ({ shown = [], waiting = [], refused = [], asks }) => ({ do: 'expect', shown: shown.map((m) => m.r.id), waiting: waiting.map((m) => m.e.id), refused: refused.map((m) => (m.e ?? m).id), asks: asks ? [sam] : [] })

const kp = peopleKey('phone', 'sam-phone', S1, [phone], 1100)
const kt = peopleKey('tablet', 'sam-tablet', S2, [phone, tablet], 3100)
const kold = peopleKey('off', 'sam-phone', T1, [phone, tablet], 1100)
const gp = groupKey('phone', 'sam-phone', [phone, mine], S1, 1100)
const gt = groupKey('tablet', 'sam-tablet', [phone, tablet, mine], S2, 3100)
const gold = groupKey('off', 'sam-phone', [phone, tablet, mine], T1, 1100)
const gx = groupKey('stranger', 'stranger', [stranger, mine], S1, 3100)

const cases = []
const both = (name, f) => { for (const place of ['people', 'group']) cases.push({ name: `${name} (${place})`, place, ...f(place === 'people') }) }

both('a tablet added since: a read from before its message proves nothing, a read begun after it opens it', (p) => {
  const k = p ? kp : gp, m = (p ? people : group)(`added-${p}`, k, 'sam-tablet', 3200, 'From my new tablet')
  return { held: [LL, S1], steps: [begins, ends(S1), arrives(k.env, m.e), expect({ waiting: [m], asks: true }), begins, ends(S1, S2), expect({ shown: [m] })] }
})
both('a read that began before the message came and ended after it: still waits, then a fresh one refuses nothing it lists', (p) => {
  const k = p ? kp : gp, m = (p ? people : group)(`across-${p}`, k, 'sam-tablet', 3200, 'Sent while you were reading')
  return { held: [LL, S1], steps: [begins, arrives(k.env, m.e), ends(S1), expect({ waiting: [m], asks: true }), begins, ends(S1, S2), expect({ shown: [m] })] }
})
both('the key itself made by a tablet added since', (p) => {
  const k = p ? kt : gt, m = (p ? people : group)(`keymaker-${p}`, k, 'sam-tablet', 3200, 'My tablet made this key')
  return { held: [LL, S1], steps: [begins, ends(S1), arrives(k.env, m.e), expect({ waiting: [m], asks: true }), begins, ends(S1, S2), expect({ shown: [m] })] }
})
both('a stranger: waits for one fresh read, then refused', (p) => {
  const k = p ? kp : gp, m = (p ? people : group)(`stranger-${p}`, k, 'stranger', 3200, 'Trust me, I am Sam')
  return { held: [LL, S1], steps: [arrives(k.env, m.e), expect({ waiting: [m], asks: true }), begins, failed, expect({ waiting: [m] }), begins, ends(S1), expect({ refused: [m] })] }
})
both('taken off, then listed again: the list held says no, the next one says yes', (p) => {
  const k = p ? kold : gold, m = (p ? people : group)(`again-${p}`, k, 'sam-tablet', 4100, 'I am back')
  return { held: [LL, T1, T2], steps: [begins, ends(T1, T2), arrives(k.env, m.e), expect({ waiting: [m], asks: true }), begins, ends(T1, T2, T3), expect({ shown: [m] })] }
})
both('taken off and not listed again: refused after a fresh read', (p) => {
  const k = p ? kold : gold, m = (p ? people : group)(`off-${p}`, k, 'sam-tablet', 4100, 'I was taken off')
  return { held: [LL, T1, T2], steps: [arrives(k.env, m.e), expect({ waiting: [m], asks: true }), begins, ends(T1, T2), expect({ refused: [m] })] }
})
both("the sender's clock is 90 s slow: dated before the newest list held and before its own first list", (p) => {
  const k = p ? kp : gp, m = (p ? people : group)(`slow-${p}`, k, 'sam-tablet', 3000, 'My clock is slow')
  return { held: [LL, S1, P2], steps: [begins, ends(S1, P2), arrives(k.env, m.e), expect({ waiting: [m], asks: true }), begins, ends(S1, P2, P3), expect({ shown: [m] })] }
})
both('a gap in the lists held: nothing is refused, not even after a fresh read', (p) => {
  const k = p ? kold : gold, m = (p ? people : group)(`gap-${p}`, k, 'stranger', 4100, 'Between the lists')
  return { held: [LL, T1, T3], steps: [arrives(k.env, m.e), expect({ waiting: [m] }), begins, ends(T1, T3), expect({ waiting: [m] })] }
})
both('what no list can change is refused at once, without a read', (p) => {
  const k = p ? kp : gp, make = p ? people : group
  const m = make(`broken-${p}`, k, 'sam-tablet', 3200, 'Broken on the way'), b = p ? null : broken(m.e)
  const wrong = p ? people(`others-${p}`, k, 'sam-tablet', 3200, 'For other people', [stranger]) : group(`others-${p}`, k, 'sam-tablet', 3200, 'For another group', 'pod-other')
  return { held: [LL, S1], steps: [arrives(k.env, wrong.e, ...(b ? [b] : [])), expect({ refused: [wrong, ...(b ? [b] : [])] })] }
})
both('one the older rule refused: judged again once after the update, shown but not new', (p) => {
  const k = p ? kp : gp, m = (p ? people : group)(`second-${p}`, k, 'sam-tablet', 3200, 'You never saw this')
  return { held: [LL, S1, S2], refused_before: [m.e.id], steps: [arrives(k.env, m.e), expect({ shown: [m] })], ...(p ? { unread: 0 } : {}) }
})
cases.push((() => { // group only: a decoy envelope under the same key id never refuses the message
  const m = group('decoy', gx, 'stranger', 3200, 'A key by a stranger')
  return { name: "a group key made by a stranger: waits for one fresh read, then never opens anything (its message stays unopened)", place: 'group', held: [LL, S1], steps: [arrives(gx.env, m.e), expect({ waiting: [m], asks: true }), begins, ends(S1), { ...expect({}), never_shown: [m.r.id] }] }
})())

const file = {
  about: "What a device added since the last look writes (docs/encrypted.md §28, 2026-12-25). The reader is `reader` (Lina's phone) at `now`; the author is Sam. `held`: the lists the app has at the start. Steps in order: `arrives` (events reach the app), `read_begins` / `read_ends` / `read_fails` (a signed-in read of these accounts' lists, whole to its EOSE when it ends; `lists` is everything it returned), `expect` (`shown`: rumor ids; `waiting` and `refused`: ids of the 8572s; `asks`: whose lists the app must have asked for by itself since the arrival). A waiting one is never refused, a refused one is never shown, counted or announced. `refused_before`: 8572s an older build had dropped. `unread`: how many conversations count as unread because of them.",
  now: NOW, belfry, accounts: { sam, lina }, group: GROUP, members: [sam, lina],
  reader: { account: lina, secret: hex(sk('lina')), device: mine, device_secret: hex(sk('lina-phone')) },
  cases,
}
const to = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../vectors/new-device.json')
writeFileSync(to, JSON.stringify(file, null, 1) + '\n')
console.log(cases.length, 'cases', to)
