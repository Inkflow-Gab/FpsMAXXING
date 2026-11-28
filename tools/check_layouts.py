"""Fails when a layout view has no explicit layout_width/layout_height.

Styles cannot carry android:layout_* attributes (they are layout params applied by the
parent), so a view relying on a style for its size crashes inflation at runtime. CI runs this
before the build so that class of crash never ships again.
"""
import glob
import sys
import xml.etree.ElementTree as ET

ANDROID = '{http://schemas.android.com/apk/res/android}'
SKIP = {'include', 'merge', 'requestFocus'}


def main() -> int:
    problems = []
    for path in sorted(glob.glob('app/src/main/res/layout/*.xml')):
        for element in ET.parse(path).getroot().iter():
            if not isinstance(element.tag, str):
                continue
            tag = element.tag.split('}')[-1]
            if tag in SKIP:
                continue
            missing = [
                name for name in ('layout_width', 'layout_height')
                if ANDROID + name not in element.attrib
            ]
            if missing:
                problems.append((path, tag, element.attrib.get(ANDROID + 'id', '(no id)'), missing))
    for path, tag, view_id, missing in problems:
        print(f'{path}: {tag} {view_id} is missing {", ".join(missing)}')
    print(f'{len(problems)} element(s) missing layout params')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
