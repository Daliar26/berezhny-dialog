import unittest
from app.rewriter import rewrite_text, rewrite_with_notes

class RewriterTests(unittest.TestCase):
    def test_softens_generalization(self):
        self.assertIn("мне часто кажется", rewrite_text("Ты всегда опаздываешь"))

    def test_preserves_unmatched_text(self):
        self.assertEqual("Спасибо, что выслушал.", rewrite_text("Спасибо, что выслушал."))

    def test_returns_review_note(self):
        result = rewrite_with_notes("Успокойся!!")
        self.assertTrue(result["changed"])
        self.assertIn("проверьте", result["note"].lower())

if __name__ == "__main__":
    unittest.main()
