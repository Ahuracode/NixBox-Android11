#!/usr/bin/env python3
"""Checks that the app's compiled classes only use Android (and java.*) APIs that exist on Android 11 (API 30), or use newer ones
behind a version check that is listed in ALLOWED below (each entry was checked by hand in the source).

usage: api30-check.py CLASSES_DIR API_VERSIONS_XML     (api-versions.xml is in $ANDROID_HOME/platforms/android-NN/data/)
Exit 0 when every reference is known on API 30 or allowed; 1 otherwise. Needs javap (JDK).
"""
import os, re, subprocess, sys, xml.etree.ElementTree as ET

MIN = 30
# newer APIs that the code reaches only on newer Android versions (file: guard)
ALLOWED = {
    "android/os/Build.SOC_MODEL": "Device.soc(): Build.VERSION.SDK_INT >= 31",
    "android/os/Build.SOC_MANUFACTURER": "Device.soc(): Build.VERSION.SDK_INT >= 31",
    "android/app/Service.startForeground(ILandroid/app/Notification;I)V": "Box: SDK_INT >= 34 only (API 29 anyway)",
}

def level(v):
    # API levels: "30", and since API 36's minor releases also "36.1" or "37.0"; the major level decides what Android 11 has
    return int(str(v).split(".")[0])

def load_api(path):
    root = ET.parse(path).getroot(); classes = {}
    for c in root.iter("class"):
        since = level(c.get("since", "1")); name = c.get("name")
        members = {}
        for m in list(c.findall("method")) + list(c.findall("field")):
            members[m.get("name")] = level(m.get("since", since)), m.get("removed")
        ext = [e.get("name") for e in c.findall("extends")] + [e.get("name") for e in c.findall("implements")]
        classes[name] = (since, members, ext)
    return classes

def javap(files):
    out = subprocess.run(["javap", "-v", "-p"] + files, capture_output=True, text=True, check=True).stdout
    return out

def main():
    cdir, apixml = sys.argv[1], sys.argv[2]
    api = load_api(apixml)
    files = [os.path.join(d, f) for d, _, fs in os.walk(cdir) for f in fs if f.endswith(".class")]
    own_super = {}; refs = set(); cur = None
    for chunk in [files[i:i + 200] for i in range(0, len(files), 200)]:
        for line in javap(chunk).splitlines():
            m = re.match(r"^(?:public |final |abstract |private |protected |static )*(?:class|interface|enum) (\S+)(?: extends (\S+))?", line.strip())
            if m and ("Classfile" not in line):
                cur = m.group(1).replace(".", "/").split("<")[0]
                if m.group(2): own_super[cur] = m.group(2).replace(".", "/").split("<")[0]
            m = re.search(r"= (Methodref|InterfaceMethodref|Fieldref)\s+\S+\s+// (\S+)\.(\S+?):(\S+)$", line)
            if m:
                kind, cls, name, desc = m.groups(); refs.add((kind, cls.strip('"'), name.strip('"'), desc))
            m = re.search(r"= Class\s+\S+\s+// (\S+)$", line)
            if m: refs.add(("Class", m.group(1).strip('"'), "", ""))
    def framework(cls):
        seen = 0
        while cls not in api and cls in own_super and seen < 20: cls = own_super[cls]; seen += 1
        return cls if cls in api else None
    def find(cls, key, depth=0):
        if cls not in api or depth > 15: return None
        since, members, ext = api[cls]
        if key in members: return members[key][0]
        for e in ext:
            r = find(e, key, depth + 1)
            if r is not None: return r
        return None
    bad = []; checked = 0
    for kind, cls, name, desc in sorted(refs):
        if cls.startswith("["): continue
        fw = framework(cls)
        if fw is None: continue
        checked += 1
        if kind == "Class":
            since = api[fw][0]; label = fw
        else:
            key = name + desc if kind != "Fieldref" else name
            since = find(fw, key)
            label = f"{fw}.{key}"
            if since is None: continue          # member not in the public API list (e.g. an app override); the class itself is checked
            since = max(since, api[fw][0]) if fw == cls else since
        if since > MIN and label not in ALLOWED and f"{cls}.{name}" not in ALLOWED:
            bad.append(f"API {since}: {label}  (referenced as {cls}.{name})")
    print(f"api30-check: {checked} framework references checked against API {MIN}")
    for k, v in ALLOWED.items(): print(f"  allowed (guarded): {k} -- {v}")
    if bad:
        print("NOT available on Android 11 and not guarded:"); [print("  " + b) for b in bad]; sys.exit(1)
    print("PASS: nothing needs more than API 30 outside version checks")

if __name__ == "__main__":
    main()
