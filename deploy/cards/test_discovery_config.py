"""Exercise configuration generation without contacting any provider."""
from pathlib import Path
import runpy
import unittest


render = runpy.run_path(str(Path(__file__).with_name("render-discovery.py")))["render"]


class DiscoverySettingsTest(unittest.TestCase):
    def test_separates_keys_and_uses_only_loopback(self):
        env, proxy = render("https://model.example:8443/v1/", "remote-test", "local-test")
        self.assertNotIn("remote-test", env)
        self.assertIn("SKILLHUB_DISCOVERY_EMBEDDING_DIMENSIONS=512\n", env)
        self.assertIn("SKILLHUB_DISCOVERY_SELECTOR_MODEL=qwen3.8-flash\n", env)
        self.assertNotIn("model.example", env)
        self.assertEqual(env.count("_SECRET=local-test"), 2)
        self.assertEqual(env.count("_ENDPOINT=http://127.0.0.1:981/"), 2)
        self.assertIn("listen 127.0.0.1:981;", proxy)
        self.assertIn('$http_authorization != "Bearer local-test"', proxy)
        self.assertIn('Authorization "Bearer remote-test"', proxy)
        self.assertIn('proxy_ssl_verify on;', proxy)
        self.assertEqual(proxy.count("proxy_pass https://model.example:8443/v1/"), 2)
        self.assertNotIn("/v1/v1/", proxy)

    def test_reranking_is_opt_in_with_a_separate_authenticated_route(self):
        orig, proxy = render("https://example.org", "upstream", "local")
        self.assertNotIn("RERANKER", orig)
        self.assertNotIn("/v1/rerank", proxy)
        env, proxy = render("https://example.org", "upstream", "local", rerank=True)
        self.assertTrue(env.startswith(orig))
        self.assertIn("SKILLHUB_DISCOVERY_RERANKER_SECRET=local", env)
        self.assertIn("SKILLHUB_DISCOVERY_RERANKER_ENDPOINT=http://127.0.0.1:981/v1/rerank", env)
        self.assertNotIn("upstream", env)
        self.assertIn("location = /v1/rerank { proxy_pass https://example.org/v1/rerank; }", proxy)

    def test_rejects_ambiguous_endpoints_and_config_injection(self):
        for url in ("file:///var", "https://test@model.example", "https://example.org/x",
                    "http://example.org:90000", "http://example.org?token=1", "http://a;include"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                render(url, "key", "local")
        for key in ("", "k$host", 'x";include x;', "key\nvalue"):
            with self.subTest(key=key), self.assertRaises(ValueError):
                render("https://example.org", key, "local")


if __name__ == "__main__":
    unittest.main()
