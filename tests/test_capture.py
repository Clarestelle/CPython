import unittest
from capture import clean, capture

class CaptureSafetyTests(unittest.TestCase):
    def test_redacts_sensitive_values_and_pii(self):
        value=clean('token=abc sitekey:xyz 192.0.2.1 user@example.com')
        self.assertNotIn('abc',value); self.assertNotIn('xyz',value)
        self.assertNotIn('192.0.2.1',value); self.assertNotIn('user@example.com',value)
    def test_removes_url_query_strings_and_password_values(self):
        value=clean('<script src="https://example.test/api.js?token=secret&x=1"></script><input type="password" value="dummy">')
        self.assertNotIn('?token=',value); self.assertNotIn('secret',value)
        self.assertNotIn('value="dummy"',value)
    def test_never_fetches_block_samples(self):
        with self.assertRaises(ValueError):
            capture({"id":"natural-block","source_type":"own_capture","capture_class":"block",
                     "url":"https://example.com/","allowed_hosts":["example.com"]})
    def test_query_strings_rejected_in_source_urls(self):
        with self.assertRaises(ValueError):
            capture({"id":"bad","source_type":"vendor_demo","capture_class":"negative",
                     "url":"https://example.com/?token=abc","allowed_hosts":["example.com"]})

if __name__=="__main__": unittest.main()
