import unittest
from tools.evo.coding_network import CodingNetwork, PROVIDERS, is_free_model

class GeminiCodingBanMatrixTest(unittest.TestCase):
    def test_is_free_model_rejects_gemini(self):
        banned = ['google/gemini-3-flash:free', 'gemini-2.5-flash', 'gemini-pro', 'google/gemini-1.5-flash']
        for p in PROVIDERS:
            for m in banned:
                self.assertFalse(is_free_model(p, m, {}), f"{p.slug} allowed {m}")

    def test_status_flags_disabled(self):
        status = CodingNetwork().status()
        self.assertFalse(status['gemini_coding_enabled'])
        self.assertFalse(status['paid_fallback_enabled'])

    def test_no_gemini_in_provider_free_models(self):
        status = CodingNetwork().status()
        for entry in status['providers']:
            for model in entry.get('free_models', []):
                self.assertNotIn('gemini', model.lower(), f"{entry['slug']} lists gemini model {model}")

if __name__ == '__main__':
    unittest.main()
