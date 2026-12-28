import json
import re
import struct
import unittest

import build_signals


class SignalLibrary(unittest.TestCase):
    """The two libraries in Git are for the right processors, export what SignalOwner calls, and come from the source."""

    def test_each_processor_has_its_library_with_both_functions(self):
        java = (build_signals.ROOT / 'app/src/main/java/com/fongmi/android/tv/diagnostics/SignalOwner.java').read_text(encoding='utf-8')
        natives = re.findall(r'static native long (\w+)\(int', java)
        self.assertEqual(natives, ['chained', 'kernel'])
        for abi, machine in (('arm64-v8a', 183), ('armeabi-v7a', 40)):
            data = (build_signals.LIBRARIES / abi / build_signals.NAME).read_bytes()
            self.assertEqual(data[:4], b'\x7fELF')
            self.assertEqual(struct.unpack_from('<H', data, 18)[0], machine)
            for name in natives:
                self.assertIn(f'Java_com_fongmi_android_tv_diagnostics_SignalOwner_{name}\0'.encode(), data)

    def test_the_libraries_are_what_the_source_gives(self):
        version = json.loads((build_signals.ROOT / 'scripts/native/sources.lock.json').read_text(encoding='utf-8'))['ndk']
        try:
            build_signals.compiler(version)
        except SystemExit as missing:
            self.skipTest(str(missing))
        import tempfile
        with tempfile.TemporaryDirectory() as folder:
            for abi, path in build_signals.build(folder, build_signals.TARGETS, version).items():
                self.assertEqual(path.read_bytes(), (build_signals.LIBRARIES / abi / build_signals.NAME).read_bytes(), abi)


if __name__ == '__main__':
    unittest.main()
