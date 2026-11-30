#!/usr/bin/env python3
"""Generates rsrc_windows_amd64.syso (icon, version info, manifest) for the Go linker.

Usage: python3 tools/mkrsrc.py assets/icon.ico 2.0.0.0 rsrc_windows_amd64.syso
"""
import struct
import sys

MANIFEST = b'''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<assembly xmlns="urn:schemas-microsoft-com:asm.v1" manifestVersion="1.0">
  <assemblyIdentity type="win32" name="WallKeys" version="%s" processorArchitecture="amd64"/>
  <description>WallKeys</description>
  <trustInfo xmlns="urn:schemas-microsoft-com:asm.v3">
    <security><requestedPrivileges><requestedExecutionLevel level="asInvoker" uiAccess="false"/></requestedPrivileges></security>
  </trustInfo>
  <compatibility xmlns="urn:schemas-microsoft-com:compatibility.v1">
    <application><supportedOS Id="{8e0f7a12-bfb3-4fe8-b9a5-48fd50a15a9a}"/></application>
  </compatibility>
  <application xmlns="urn:schemas-microsoft-com:asm.v3">
    <windowsSettings>
      <dpiAware xmlns="http://schemas.microsoft.com/SMI/2005/WindowsSettings">true/pm</dpiAware>
      <dpiAwareness xmlns="http://schemas.microsoft.com/SMI/2016/WindowsSettings">PerMonitorV2</dpiAwareness>
    </windowsSettings>
  </application>
  <dependency><dependentAssembly>
    <assemblyIdentity type="win32" name="Microsoft.Windows.Common-Controls" version="6.0.0.0"
      processorArchitecture="*" publicKeyToken="6595b64144ccf1df" language="*"/>
  </dependentAssembly></dependency>
</assembly>
'''


def pad4(b):
    return b + b'\0' * (-len(b) % 4)


def ver_block(key, value=b'', wtype=0, value_len=None, children=()):
    k = (key + '\0').encode('utf-16-le')
    body = pad4(struct.pack('<HHH', 0, 0, wtype) + k)
    body += value
    kids = b''
    for c in children:
        kids = pad4(kids) + c
    if children:
        body = pad4(body) + kids
    if value_len is None:
        value_len = len(value)
    return struct.pack('<HHH', len(body), value_len, wtype) + body[6:]


def version_info(ver):
    parts = [int(x) for x in ver.split('.')] + [0, 0, 0, 0]
    ms, ls = (parts[0] << 16) | parts[1], (parts[2] << 16) | parts[3]
    fixed = struct.pack('<13I', 0xFEEF04BD, 0x00010000, ms, ls, ms, ls, 0x3F, 0, 0x40004, 1, 0, 0, 0)
    strings = {
        'CompanyName': 'WallKeys',
        'FileDescription': 'WallKeys - touch macro pad server for wall tablets',
        'FileVersion': ver,
        'InternalName': 'WallKeys',
        'LegalCopyright': '',
        'OriginalFilename': 'WallKeys.exe',
        'ProductName': 'WallKeys',
        'ProductVersion': ver,
    }
    entries = []
    for k, v in strings.items():
        val = (v + '\0').encode('utf-16-le')
        entries.append(ver_block(k, val, 1, len(v) + 1))
    table = ver_block('040904B0', wtype=1, children=entries)
    sfi = ver_block('StringFileInfo', wtype=1, children=[table])
    var = ver_block('Translation', struct.pack('<HH', 0x0409, 0x04B0), 0)
    vfi = ver_block('VarFileInfo', wtype=1, children=[var])
    return ver_block('VS_VERSION_INFO', fixed, 0, len(fixed), children=[sfi, vfi])


def read_ico(path):
    d = open(path, 'rb').read()
    _, typ, n = struct.unpack_from('<HHH', d, 0)
    assert typ == 1
    images = []
    for i in range(n):
        w, h, cc, r, planes, bpp, size, off = struct.unpack_from('<BBBBHHII', d, 6 + 16 * i)
        images.append(((w, h, cc, r, planes, bpp), d[off:off + size]))
    return images


def build(ico, ver, out):
    images = read_ico(ico)
    grp = struct.pack('<HHH', 0, 1, len(images))
    for i, ((w, h, cc, r, planes, bpp), data) in enumerate(images):
        grp += struct.pack('<BBBBHHIH', w, h, cc, r, planes, bpp, len(data), i + 1)

    # type -> list of (id, data)
    res = {
        3: [(i + 1, data) for i, (_, data) in enumerate(images)],  # RT_ICON
        14: [(1, grp)],                                           # RT_GROUP_ICON
        16: [(1, version_info(ver))],                             # RT_VERSION
        24: [(1, MANIFEST % ver.encode())],                       # RT_MANIFEST
    }
    lang = 0x0409

    # Layout: root dir | type dirs | name dirs | lang dirs | data entries | raw data
    def dir_size(n):
        return 16 + 8 * n

    types = sorted(res)
    off = dir_size(len(types))
    type_off = {}
    for t in types:
        type_off[t] = off
        off += dir_size(len(res[t]))
    name_off = {}
    for t in types:
        for rid, _ in res[t]:
            name_off[(t, rid)] = off
            off += dir_size(1)
    entry_off = {}
    for t in types:
        for rid, _ in res[t]:
            entry_off[(t, rid)] = off
            off += 16
    data_off = {}
    for t in types:
        for rid, data in res[t]:
            off += -off % 8
            data_off[(t, rid)] = off
            off += len(data)

    sec = bytearray(off)

    def put_dir(at, ids_targets):
        struct.pack_into('<IIHHHH', sec, at, 0, 0, 0, 0, 0, len(ids_targets))
        for i, (ident, target) in enumerate(ids_targets):
            struct.pack_into('<II', sec, at + 16 + 8 * i, ident, target)

    put_dir(0, [(t, 0x80000000 | type_off[t]) for t in types])
    relocs = []
    for t in types:
        put_dir(type_off[t], [(rid, 0x80000000 | name_off[(t, rid)]) for rid, _ in res[t]])
        for rid, data in res[t]:
            put_dir(name_off[(t, rid)], [(lang, entry_off[(t, rid)])])
            e = entry_off[(t, rid)]
            struct.pack_into('<IIII', sec, e, data_off[(t, rid)], len(data), 0, 0)
            relocs.append(e)  # OffsetToData is an RVA -> needs ADDR32NB relocation
            sec[data_off[(t, rid)]:data_off[(t, rid)] + len(data)] = data

    sec = bytes(sec)
    raw_ptr = 20 + 40
    reloc_ptr = raw_ptr + len(sec)
    sym_ptr = reloc_ptr + 10 * len(relocs)
    out_b = struct.pack('<HHIIIHH', 0x8664, 1, 0, sym_ptr, 1, 0, 0)
    out_b += struct.pack('<8sIIIIIIHHI', b'.rsrc', 0, 0, len(sec), raw_ptr, reloc_ptr, 0, len(relocs), 0, 0x40000040)
    out_b += sec
    for r in relocs:
        out_b += struct.pack('<IIH', r, 0, 3)  # IMAGE_REL_AMD64_ADDR32NB against symbol 0
    out_b += struct.pack('<8sIhHBB', b'.rsrc', 0, 1, 0, 3, 0)
    out_b += struct.pack('<I', 4)  # empty string table
    open(out, 'wb').write(out_b)
    print(f'{out}: {len(out_b)} bytes, {len(images)} icon images')


if __name__ == '__main__':
    build(sys.argv[1], sys.argv[2], sys.argv[3])
