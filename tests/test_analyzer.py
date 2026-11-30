import unittest
from app.analyzer import analyze_dialogue

class AnalyzerTests(unittest.TestCase):
    def test_detects_absolute_language(self):
        result = analyze_dialogue([{"body": "Ты всегда меня перебиваешь"}])
        self.assertTrue(any(x["type"] == "обобщения" for x in result["findings"]))

    def test_empty_dialogue_has_suggestion(self):
        result = analyze_dialogue([])
        self.assertEqual(0, result["message_count"])
        self.assertTrue(result["suggestions"])

if __name__ == "__main__":
    unittest.main()
