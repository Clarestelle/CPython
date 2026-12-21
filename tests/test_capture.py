import hashlib, unittest
from capture import clean, capture, ALLOWED_TYPES, extract_excerpt

class CaptureSafetyTests(unittest.TestCase):
    def test_redacts_sensitive_values_and_pii(self):
        value=clean('token=abc sitekey:xyz 192.0.2.1 user@example.com')
        self.assertNotIn('abc',value); self.assertNotIn('xyz',value)
        self.assertNotIn('192.0.2.1',value); self.assertNotIn('user@example.com',value)
    def test_redacts_csp_nonce(self):
        value=clean('<script nonce="random-csp-nonce">')
        self.assertNotIn('random-csp-nonce',value)
    def test_never_fetches_block_samples(self):
        with self.assertRaises(ValueError):
            capture({"id":"natural-block","source_type":"own_capture","capture_class":"block",
                     "url":"https://example.com/","allowed_hosts":["example.com"]})
    def test_prosopo_widget_excerpt_selects_real_mount_markup(self):
        html='<html><body>' + ('x' * 500) + '<div class="procaptcha"></div></body></html>'
        excerpt=extract_excerpt(html, "widget_present")
        self.assertIn('<div class="procaptcha">', excerpt)

    def test_prosopo_sdk_excerpt_selects_script_for_attribution(self):
        html='<html><body>' + ('x' * 500) + '<script src="https://js.prosopo.io/js/procaptcha.bundle.js"></script></body></html>'
        excerpt=extract_excerpt(html, "attribution_only")
        self.assertIn('js.prosopo.io/js/procaptcha.bundle.js', excerpt)

    def test_public_site_is_an_explicit_source_type(self):
        self.assertIn("public_site", ALLOWED_TYPES)
    def test_query_strings_rejected(self):
        with self.assertRaises(ValueError):
            capture({"id":"bad","source_type":"vendor_demo","capture_class":"negative",
                     "url":"https://example.com/?token=abc","allowed_hosts":["example.com"]})

if __name__=="__main__": unittest.main()
