# Masked identity of libsecp256k1-jni.so, for the release and debug package tasks.
# Standard library only; run with python3 -I. The note walk matches the release
# check's soid.py: SHA-256 of the stripped library with its GNU build id zeroed.
#
#   gnu-build-id.py id FILE
#   gnu-build-id.py check APK_OR_DIR PINFILE ABI [ABI...]
#
# check requires the APK to contain lib/<abi>/libsecp256k1-jni.so for each ABI
# and for no other ABI, and each masked hash to equal the pin line "<hash> <abi>".
import hashlib, os, struct, sys, zipfile

def build_id_range(b):
    if b[:4] != b"\x7fELF": raise ValueError("not ELF")
    is64 = b[4] == 2
    if b[5] != 1: raise ValueError("big-endian ELF not expected")
    if is64:
        shoff, = struct.unpack_from("<Q", b, 0x28); shentsize, shnum, shstrndx = struct.unpack_from("<HHH", b, 0x3A)
    else:
        shoff, = struct.unpack_from("<I", b, 0x20); shentsize, shnum, shstrndx = struct.unpack_from("<HHH", b, 0x2E)
    def sh(i):
        o = shoff + i * shentsize
        if is64:
            name, typ = struct.unpack_from("<II", b, o); off, size = struct.unpack_from("<QQ", b, o + 0x18)
        else:
            name, typ = struct.unpack_from("<II", b, o); off, size = struct.unpack_from("<II", b, o + 0x10)
        return name, typ, off, size
    _, _, stroff, _ = sh(shstrndx)
    for i in range(shnum):
        name, typ, off, size = sh(i)
        end = b.index(b"\0", stroff + name)
        if b[stroff + name:end] == b".note.gnu.build-id" and typ == 7:
            namesz, descsz, ntype = struct.unpack_from("<III", b, off)
            if ntype != 3 or b[off + 12:off + 12 + namesz] != b"GNU\0": raise ValueError("unexpected build-id note")
            d = off + 12 + ((namesz + 3) & ~3)
            if d + descsz > off + size: raise ValueError("build-id note overruns its section")
            return d, d + descsz
    return None

def masked_bytes(b):
    r = build_id_range(b)
    if r is None:
        return b, None
    return b[:r[0]] + bytes(r[1] - r[0]) + b[r[1]:], r

def ident(label, b):
    masked, r = masked_bytes(b)
    bid = "none" if r is None else "%s@0x%x-0x%x" % (b[r[0]:r[1]].hex(), r[0], r[1] - 1)
    print("%s size=%d sha256=%s build-id=%s masked=%s" % (
        label, len(b), hashlib.sha256(b).hexdigest(), bid, hashlib.sha256(masked).hexdigest()))

def pins(path):
    found = {}
    for raw in open(path, encoding="utf-8"):
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) != 2 or len(parts[0]) != 64:
            raise SystemExit("pin line must be 64 hex digits and an abi: %s" % raw.rstrip())
        digest, abi = parts
        if abi in found:
            raise SystemExit("duplicate pin for %s" % abi)
        found[abi] = digest
    return found

def resolve_apk(path):
    if os.path.isdir(path):
        apks = sorted(name for name in os.listdir(path) if name.endswith(".apk"))
        if len(apks) != 1:
            raise SystemExit("expected one apk in %s, found %s" % (path, apks))
        return os.path.join(path, apks[0])
    return path

def check(apk, pinfile, abis):
    wanted = pins(pinfile)
    with zipfile.ZipFile(apk) as zipped:
        present = sorted(name for name in zipped.namelist() if name.endswith("/libsecp256k1-jni.so"))
        expected = sorted("lib/%s/libsecp256k1-jni.so" % abi for abi in abis)
        if present != expected:
            raise SystemExit("native libraries %s, expected %s" % (present, expected))
        for abi in abis:
            if abi not in wanted:
                raise SystemExit("no pin for %s" % abi)
            name = "lib/%s/libsecp256k1-jni.so" % abi
            masked, _ = masked_bytes(zipped.read(name))
            got = hashlib.sha256(masked).hexdigest()
            if got != wanted[abi]:
                raise SystemExit("%s masked %s != pin %s" % (abi, got, wanted[abi]))
            print("ok %s %s" % (abi, got))

def main():
    if len(sys.argv) < 2:
        raise SystemExit("usage: gnu-build-id.py id FILE | check APK_OR_DIR PINFILE ABI...")
    if sys.argv[1] == "id":
        for path in sys.argv[2:]:
            ident(path, open(path, "rb").read())
    elif sys.argv[1] == "check":
        if len(sys.argv) < 5:
            raise SystemExit("usage: gnu-build-id.py check APK_OR_DIR PINFILE ABI...")
        check(resolve_apk(sys.argv[2]), sys.argv[3], sys.argv[4:])
    else:
        raise SystemExit("usage: gnu-build-id.py id FILE | check APK_OR_DIR PINFILE ABI...")

if __name__ == "__main__":
    main()
