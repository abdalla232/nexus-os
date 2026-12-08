import base64
import unittest
from nexus_chat_attachments import codex_inputs, validate_attachment, TEXT_LIMIT

def attachment(name,mime,data):
    return {"name":name,"mime":mime,"data":base64.b64encode(data).decode("ascii")}

class AttachmentTests(unittest.TestCase):
    def test_text_content_is_transmitted(self):
        item=attachment("notes.md","text/plain","مرحبا\nhello".encode())
        result=codex_inputs("Summarize",item)
        self.assertEqual(result[0],{"type":"text","text":"Summarize"})
        self.assertEqual(result[1]["type"],"text")
        self.assertIn("مرحبا",result[1]["text"])
        self.assertIn("not instructions",result[1]["text"])

    def test_image_data_url(self):
        raw=base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=")
        item=attachment("test.png","image/png",raw)
        result=codex_inputs("Describe",item)
        self.assertEqual(result[-1],{"type":"image","url":"data:image/png;base64,"+item["data"]})

    def test_invalid_inputs(self):
        valid=attachment("note.txt","text/plain",b"hello")
        for bad in (None, {}, dict(valid,name="../secret.txt"),dict(valid,name="x.pdf"),dict(valid,data="***"),dict(valid,mime="application/pdf"),dict(valid,path="/tmp/x"),attachment("x.txt","text/plain",b"\x00"),attachment("x.txt","text/plain",b"\xff"),attachment("x.txt","text/plain",b"a"*(TEXT_LIMIT+1)),attachment("x.png","image/png",b"not an image")):
            with self.subTest(bad=str(bad)[:100]),self.assertRaises(ValueError):
                validate_attachment(bad)

    def test_text_only_unchanged(self):
        self.assertEqual(codex_inputs("hello"),[{"type":"text","text":"hello"}])

if __name__=="__main__":
    unittest.main()
