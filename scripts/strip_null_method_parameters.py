#!/usr/bin/env python3
"""Gỡ MethodParameters có name_index=0 khỏi jar dependency (bản copy build-work).

Root cause 0.9.116: libadb-android 3.1.1 + spake2-android 2.2.1 chứa
3 enum class (PairingConnectionCtx$Role/$State, Spake2Role) mà
MethodParameters của valueOf/<init> có name_index=0 (tham số
mandated/synthetic của enum). D8 của build-tools 34.0.0
(R8 8.2.2-dev) NPE "String.length() because <parameter1> is null"
trên các class này, mọi --min-api/--no-desugaring/--debug đều crash.

MethodParameters chỉ là metadata reflection (Parameter.getName());
gỡ thuộc tính hỏng không đổi bytecode/descriptor/hành vi enum.
Chỉ gỡ đúng thuộc tính có name_index=0, giữ nguyên mọi entry còn lại
byte-for-byte. Jar gốc trong libs/adb (đã pin SHA-256) không bị đụng;
build.sh chỉ chạy script này trên bản copy trong build-work/libs.

Dùng: strip_null_method_parameters.py <jar> [<jar> ...]
In ra số class/thuộc tính đã gỡ cho từng jar; lỗi parse -> thoát != 0
(fail-closed, không để jar hỏng lọt vào d8).
"""
import struct
import sys
import zipfile
import os
import tempfile


def _cp_utf8(data):
    """Trả (cp list, offset sau constant pool)."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("not a class file")
    pos = 8
    cp_count = struct.unpack(">H", data[pos:pos + 2])[0]
    pos += 2
    cp = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:  # Utf8
            ln = struct.unpack(">H", data[pos:pos + 2])[0]
            pos += 2
            cp[i] = data[pos:pos + ln].decode("utf-8", "replace")
            pos += ln
        elif tag in (7, 8, 16, 19, 20):
            pos += 2
        elif tag in (9, 10, 11, 12, 17, 18, 3, 4):
            pos += 4
        elif tag in (5, 6):  # long/double chiếm 2 slot
            pos += 8
            i += 1
        elif tag == 15:
            pos += 3
        else:
            raise ValueError(f"unknown constant pool tag {tag}")
        i += 1
    return cp, pos


def _is_bad_method_parameters(cp, name_idx, body):
    if cp[name_idx] != "MethodParameters" or not body:
        return False
    count = body[0]
    if len(body) < 1 + count * 4:
        raise ValueError("truncated MethodParameters")
    return any(
        struct.unpack(">H", body[1 + k * 4:3 + k * 4])[0] == 0
        for k in range(count)
    )


def strip_class(data):
    """Trả (bytes mới, số thuộc tính đã gỡ). Không hỏng -> giữ nguyên."""
    cp, pos = _cp_utf8(data)
    out = bytearray(data[:pos])
    # access_flags, this_class, super_class
    out += data[pos:pos + 6]
    pos += 6
    iface_count = struct.unpack(">H", data[pos:pos + 2])[0]
    out += data[pos:pos + 2 + 2 * iface_count]
    pos += 2 + 2 * iface_count
    removed = 0
    for _kind in ("fields", "methods"):
        count = struct.unpack(">H", data[pos:pos + 2])[0]
        out += data[pos:pos + 2]
        pos += 2
        for _ in range(count):
            header = data[pos:pos + 8]
            attr_count = struct.unpack(">H", header[6:8])[0]
            pos += 8
            kept = bytearray()
            kept_count = 0
            for _ in range(attr_count):
                name_idx, attr_len = struct.unpack(
                    ">HI", data[pos:pos + 6])
                body = data[pos + 6:pos + 6 + attr_len]
                if _is_bad_method_parameters(cp, name_idx, body):
                    removed += 1
                else:
                    kept += data[pos:pos + 6 + attr_len]
                    kept_count += 1
                pos += 6 + attr_len
            out += header[:6] + struct.pack(">H", kept_count) + kept
    out += data[pos:]  # class-level attributes, nguyên trạng
    return (bytes(out) if removed else data), removed


def strip_jar(path):
    with zipfile.ZipFile(path) as zin:
        infos = zin.infolist()
        entries = [(info, zin.read(info.filename)) for info in infos]
    changed_classes = 0
    removed = 0
    new_entries = []
    for info, blob in entries:
        if info.filename.endswith(".class"):
            blob, n = strip_class(blob)
            if n:
                changed_classes += 1
                removed += n
        new_entries.append((info, blob))
    if not removed:
        print(f"{path}: 0 MethodParameters hỏng, giữ nguyên")
        return 0
    fd, tmp = tempfile.mkstemp(
        dir=os.path.dirname(os.path.abspath(path)), suffix=".jar.tmp")
    os.close(fd)
    try:
        with zipfile.ZipFile(tmp, "w") as zout:
            for info, blob in new_entries:
                zi = zipfile.ZipInfo(info.filename, info.date_time)
                zi.compress_type = info.compress_type
                zi.external_attr = info.external_attr
                zout.writestr(zi, blob)
        os.replace(tmp, path)
    except BaseException:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise
    print(f"{path}: gỡ {removed} MethodParameters name_index=0 "
          f"trong {changed_classes} class")
    return removed


def main(argv):
    if len(argv) < 2:
        print(__doc__, file=sys.stderr)
        return 2
    for path in argv[1:]:
        strip_jar(path)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
