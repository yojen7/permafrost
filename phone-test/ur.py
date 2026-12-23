"""Joins the parts of an animated QR code (Uniform Resources, BCR-2020-005) into the bytes they carry."""
import binascii, hashlib, struct

BYTEWORDS = (
    "able acid also apex aqua arch atom aunt away axis back bald barn belt beta bias blue body brag brew "
    "bulb buzz calm cash cats chef city claw code cola cook cost crux curl cusp cyan dark data days deli "
    "dice diet door down draw drop drum dull duty each easy echo edge epic even exam exit eyes fact fair "
    "fern figs film fish fizz flap flew flux foxy free frog fuel fund gala game gear gems gift girl glow "
    "good gray grim guru gush gyro half hang hard hawk heat help high hill holy hope horn huts iced idea "
    "idle inch inky into iris iron item jade jazz join jolt jowl judo jugs jump junk jury keep keno kept "
    "keys kick kiln king kite kiwi knob lamb lava lazy leaf legs liar limp lion list logo loud love luau "
    "luck lung main many math maze memo menu meow mild mint miss monk nail navy need news next noon note "
    "numb obey oboe omit onyx open oval owls paid part peck play plus poem pool pose puff puma purr quad "
    "quiz race ramp real redo rich road rock roof ruby ruin runs rust safe saga scar sets silk skew slot "
    "soap solo song stub surf swan taco task taxi tent tied time tiny toil tomb toys trip tuna twin ugly "
    "undo unit urge user vast very veto vial vibe view visa void vows wall wand warm wasp wave waxy webs "
    "what when whiz wolf work yank yawn yell yoga yurt zaps zero zest zinc zone zoom").split()
_MINIMAL = dict((w[0] + w[3], i) for i, w in enumerate(BYTEWORDS))


def crc32(b):
    return binascii.crc32(b) & 0xffffffff


def bytewords_decode_minimal(text):
    text = text.lower()
    if len(text) % 2 or len(text) < 10:
        raise ValueError("bad bytewords length")
    try:
        body = bytes(_MINIMAL[text[i:i + 2]] for i in range(0, len(text), 2))
    except KeyError:
        raise ValueError("not a byteword")
    data, check = body[:-4], body[-4:]
    if struct.pack(">I", crc32(data)) != check:
        raise ValueError("bytewords checksum mismatch")
    return data


class Reader:
    def __init__(self, b):
        self.b, self.at = b, 0

    @property
    def remaining(self):
        return len(self.b) - self.at

    def take(self, n):
        if n > self.remaining:
            raise ValueError("cut short")
        self.at += n
        return self.b[self.at - n:self.at]

    def u8(self):
        return self.take(1)[0]


def _cbor_read_head(r):
    ib = r.u8()
    major, info = ib >> 5, ib & 31
    if info < 24:
        n = info
    elif info == 24:
        n = r.u8()
        if n < 24:
            raise ValueError("non-canonical CBOR")
    elif info == 25:
        n = struct.unpack(">H", r.take(2))[0]
        if n < 0x100:
            raise ValueError("non-canonical CBOR")
    elif info == 26:
        n = struct.unpack(">I", r.take(4))[0]
        if n < 0x10000:
            raise ValueError("non-canonical CBOR")
    elif info == 27:
        n = struct.unpack(">Q", r.take(8))[0]
        if n < 0x100000000:
            raise ValueError("non-canonical CBOR")
    else:
        raise ValueError("unsupported CBOR item")
    return major, n


def cbor_unwrap_bytes(b):
    r = Reader(b)
    major, n = _cbor_read_head(r)
    if major != 2:
        raise ValueError("UR payload is not a CBOR byte string")
    out = r.take(n)
    if r.remaining:
        raise ValueError("bytes after the CBOR byte string")
    return out


M64 = (1 << 64) - 1


class Xoshiro256:
    """xoshiro256** as the UR reference implementation uses it (state from SHA-256, big-endian)."""

    def __init__(self, seed):
        if isinstance(seed, str):
            seed = seed.encode()
        d = hashlib.sha256(seed).digest()
        self.s = [int.from_bytes(d[i * 8:i * 8 + 8], "big") for i in range(4)]

    def next(self):
        s = self.s
        x = (s[1] * 5) & M64
        result = (((x << 7) | (x >> 57)) & M64) * 9 & M64
        t = (s[1] << 17) & M64
        s[2] ^= s[0]
        s[3] ^= s[1]
        s[1] ^= s[2]
        s[0] ^= s[3]
        s[2] ^= t
        s[3] = ((s[3] << 45) | (s[3] >> 19)) & M64
        return result

    def next_double(self):
        return float(self.next()) / 18446744073709551616.0

    def next_int(self, low, high):
        return int(self.next_double() * (high - low + 1)) + low


class _RandomSampler:
    """Vose's alias method, in the UR reference implementation's exact order."""

    def __init__(self, probs):
        total = 0.0
        for p in probs:
            total += p
        n = len(probs)
        P = [p * float(n) / total for p in probs]
        S, L = [], []
        for i in range(n - 1, -1, -1):
            (S if P[i] < 1 else L).append(i)
        self.probs = [0.0] * n
        self.aliases = [0] * n
        while S and L:
            a = S.pop()
            g = L.pop()
            self.probs[a] = P[a]
            self.aliases[a] = g
            P[g] += P[a] - 1
            (S if P[g] < 1 else L).append(g)
        while L:
            self.probs[L.pop()] = 1.0
        while S:
            self.probs[S.pop()] = 1.0

    def next(self, rng):
        r1 = rng.next_double()
        r2 = rng.next_double()
        i = int(float(len(self.probs)) * r1)
        return i if r2 < self.probs[i] else self.aliases[i]


def _choose_fragments(seq_num, seq_len, checksum):
    if seq_num <= seq_len:
        return [seq_num - 1]
    rng = Xoshiro256(struct.pack(">II", seq_num, checksum))
    degree = _RandomSampler([1.0 / i for i in range(1, seq_len + 1)]).next(rng) + 1
    remaining = list(range(seq_len))
    shuffled = []
    while remaining:
        shuffled.append(remaining.pop(rng.next_int(0, len(remaining) - 1)))
    return shuffled[:degree]


def _xor(a, b):
    return bytes(x ^ y for x, y in zip(a, b))


def ur_decode(parts):
    """(type, payload) from UR part strings, in any order, with repeats and mixed parts."""
    ur_type = None
    simple = {}
    mixed = []
    meta = None
    for raw in parts:
        p = raw.strip()
        if not p:
            continue
        low = p.lower()
        if not low.startswith("ur:"):
            raise ValueError("not a UR: %r" % p[:40])
        segs = low[3:].split("/")
        if ur_type is None:
            ur_type = segs[0]
        elif segs[0] != ur_type:
            raise ValueError("UR parts of different types: %s and %s" % (ur_type, segs[0]))
        if len(segs) == 2:
            return ur_type, cbor_unwrap_bytes(bytewords_decode_minimal(segs[1]))
        if len(segs) != 3:
            raise ValueError("bad UR path")
        r = Reader(bytewords_decode_minimal(segs[2]))
        major, n = _cbor_read_head(r)
        if major != 4 or n != 5:
            raise ValueError("UR part is not a 5-element CBOR array")
        vals = []
        for _ in range(4):
            mj, v = _cbor_read_head(r)
            if mj != 0:
                raise ValueError("UR part header is not unsigned")
            vals.append(v)
        mj, ln = _cbor_read_head(r)
        if mj != 2:
            raise ValueError("UR fragment is not a byte string")
        data = r.take(ln)
        if r.remaining:
            raise ValueError("bytes after the UR part")
        seq_num, seq_len, msg_len, checksum = vals
        if "%d-%d" % (seq_num, seq_len) != segs[1]:
            raise ValueError("UR sequence %s does not match its body" % segs[1])
        if meta is None:
            meta = (seq_len, msg_len, checksum, len(data))
        elif meta != (seq_len, msg_len, checksum, len(data)):
            raise ValueError("UR parts of different messages")
        idx = frozenset(_choose_fragments(seq_num, seq_len, checksum))
        mixed.append((idx, data))
        progress = True
        while progress:
            progress = False
            rest = []
            for ids, d in mixed:
                for j in list(ids):
                    if j in simple and len(ids) > 1:
                        d = _xor(d, simple[j])
                        ids = ids - {j}
                if len(ids) == 1:
                    j = next(iter(ids))
                    if j not in simple:
                        simple[j] = d
                        progress = True
                else:
                    rest.append((ids, d))
            mixed = rest
        if meta and len(simple) == meta[0]:
            msg = b"".join(simple[i] for i in range(meta[0]))[:meta[1]]
            if crc32(msg) != meta[2]:
                raise ValueError("UR message checksum mismatch")
            return ur_type, cbor_unwrap_bytes(msg)
    if meta is None:
        raise ValueError("no UR parts")
    raise ValueError("incomplete UR: %d of %d fragments" % (len(simple), meta[0]))
