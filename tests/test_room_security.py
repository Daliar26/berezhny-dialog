import unittest

from app import room_storage


class RoomCredentialTests(unittest.TestCase):
    def test_invite_codes_use_eight_unambiguous_characters(self):
        code = room_storage._new_code()
        self.assertEqual(len(code), 8)
        self.assertTrue(set(code).issubset(set(room_storage.ALPHABET)))

    def test_member_tokens_are_long_and_random(self):
        first = room_storage._new_token()
        second = room_storage._new_token()
        self.assertGreaterEqual(len(first), 40)
        self.assertNotEqual(first, second)

    def test_server_stores_digest_not_raw_token(self):
        token = room_storage._new_token()
        digest = room_storage._hash(token)
        self.assertEqual(len(digest), 64)
        self.assertNotEqual(digest, token)
        self.assertNotIn(token, digest)


if __name__ == "__main__":
    unittest.main()
