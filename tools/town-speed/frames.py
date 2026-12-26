"""The app's own work per frame from `dumpsys gfxinfo <app> framestats`: from taking the input to handing the frame over."""
import sys
cols, ms, seen = None, [], set()
for line in open(sys.argv[1], errors="replace"):
    f = [x.strip() for x in line.strip().split(",")]
    if "HandleInputStart" in f and "SyncQueued" in f:
        cols = {n: i for i, n in enumerate(f)}
    elif cols and len(f) >= len(cols) - 1 and f[0] == "0" and f[1].lstrip("-").isdigit():
        a, b, k = int(f[cols["HandleInputStart"]]), int(f[cols["SyncQueued"]]), f[cols["IntendedVsync"]]
        if k in seen or b <= a:
            continue
        seen.add(k)
        ms.append((b - a) / 1e6)
ms.sort()
if not ms:
    print("no frames")
else:
    at = lambda q: ms[min(len(ms) - 1, int(len(ms) * q))]
    print(f"{len(ms)} frames; own work ms: half under {at(.5):.1f}, 90% under {at(.9):.1f}, 95% under {at(.95):.1f}, longest {ms[-1]:.1f}; over 16.6 ms: {100 * sum(x > 16.6 for x in ms) / len(ms):.0f}%")
