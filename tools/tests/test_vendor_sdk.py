"""Public packaging invariants; no proprietary APK, Android device or network required."""
import importlib.util
from pathlib import Path
import struct
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("vendor_sdk", Path(__file__).parents[1] / "vendor_sdk.py")
vendor = importlib.util.module_from_spec(spec)
spec.loader.exec_module(vendor)


def class_metadata(descriptors):
    """Minimal DEX metadata tables, not an executable application fixture."""
    count = len(descriptors)
    strings_offset = 0x70
    types_offset = strings_offset + 4 * count
    classes_offset = types_offset + 4 * count
    data = bytearray(classes_offset + 32 * count)
    data[:8] = b"dex\n037\x00"
    struct.pack_into("<II", data, 0x38, count, strings_offset)
    struct.pack_into("<II", data, 0x40, count, types_offset)
    struct.pack_into("<II", data, 0x60, count, classes_offset)
    for index, descriptor in enumerate(descriptors):
        struct.pack_into("<I", data, strings_offset + index * 4, len(data))
        struct.pack_into("<I", data, types_offset + index * 4, index)
        struct.pack_into("<I", data, classes_offset + index * 32, index)
        length = len(descriptor.encode("utf-16-le")) // 2
        while length >= 0x80:
            data.append((length & 0x7f) | 0x80)
            length >>= 7
        data.append(length)
        data.extend(descriptor.encode("utf-8"))
        data.append(0)
    return bytes(data)


class DexMetadataTest(unittest.TestCase):
    def test_descriptors_exclude_uleb128_string_lengths(self):
        names = ["Ldev/wuling/essentials/MainActivity;", "Lkotlin/jvm/internal/Intrinsics;",
                 "Lexample/" + "LongName" * 40 + ";", "Lexample/用户;"]
        self.assertEqual(vendor.parse_dex_classes(class_metadata(names), "fixture.dex"), names)

    def test_decoded_host_classes_are_rejected(self):
        names = vendor.parse_dex_classes(class_metadata(["Lcom/yonyou/cip/sgmw/Host;"]), "fixture.dex")
        with self.assertRaisesRegex(vendor.VendorSdkError, "host classes"):
            vendor.check_class_uniqueness([{"name": "app.dex", "class_names": names}], [], False)

    def test_decoded_duplicate_classes_are_rejected(self):
        names = vendor.parse_dex_classes(class_metadata(["Lexample/Shared;"]), "fixture.dex")
        with self.assertRaisesRegex(vendor.VendorSdkError, "duplicate classes"):
            vendor.check_class_uniqueness([{"name": "app.dex", "class_names": names}],
                                         [{"name": "vendor.dex", "class_names": names}], False)

    def test_decoded_old_vendor_kotlin_is_rejected(self):
        names = vendor.parse_dex_classes(class_metadata(["Lkotlin/jvm/internal/Intrinsics;"]), "fixture.dex")
        with self.assertRaisesRegex(vendor.VendorSdkError, "old Kotlin runtime"):
            vendor.check_class_uniqueness([], [{"name": "vendor.dex", "class_names": names}], False)


class SourceApkValidationTest(unittest.TestCase):
    def test_missing_source_apk_explains_locked_314_requirement(self):
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "mywuling_original.apk"
            with self.assertRaises(vendor.VendorSdkError) as ctx:
                vendor.verify_source_apk(missing)
        message = str(ctx.exception)
        self.assertIn("mywuling_original.apk", message)
        self.assertIn("3.1.4", message)
        self.assertIn("broken", message)
        self.assertIn("noVendorSdk", message)

    def test_wrong_sha256_apk_rejects_with_locked_314_message(self):
        with tempfile.TemporaryDirectory() as tmp:
            dummy = Path(tmp) / "newer_broken.apk"
            dummy.write_bytes(b"not-the-locked-3.1.4-apk")
            with self.assertRaises(vendor.VendorSdkError) as ctx:
                vendor.verify_source_apk(dummy)
        message = str(ctx.exception)
        self.assertIn("SHA-256 mismatch", message)
        self.assertIn("3.1.4", message)
        self.assertIn("broken", message)


if __name__ == "__main__":
    unittest.main()
