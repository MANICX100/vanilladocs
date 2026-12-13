package io.github.manicx100.vanilladocs;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.util.*;

public class DocumentTest {
    @Test public void optionalPicturesPreserveTextOffsets() throws Exception {
        JSONObject json = new JSONObject("""
            {"documentId":"id","body":{"content":[{"paragraph":{"positionedObjectIds":["p"],"elements":[
              {"startIndex":1,"textRun":{"content":"Hi"}},
              {"startIndex":3,"inlineObjectElement":{"inlineObjectId":"i"}},
              {"startIndex":4,"textRun":{"content":"Bye"}}]}}]},
              "inlineObjects":{"i":{"inlineObjectProperties":{"embeddedObject":{"description":"Logo",
                "imageProperties":{"contentUri":"https://example.org/i"}}}}},
              "positionedObjects":{"p":{"positionedObjectProperties":{"embeddedObject":{
                "imageProperties":{"contentUri":"https://example.org/p"}}}}}}
            """);
        assertEquals(2,Document.parse(json,"Test").parts.size());
        Document doc = Document.parse(json,"Test",true);
        assertEquals(4,doc.parts.size());
        assertEquals("https://example.org/p",doc.parts.get(0).image);
        assertTrue(doc.parts.get(2).label.endsWith("Logo"));
        doc.parts.get(1).change(0,0,"!");
        doc.committed();
        assertEquals(5,doc.parts.get(3).base);
        assertEquals(0,doc.batch().getJSONArray("requests").length());
    }

    private static Document fixture() throws Exception {
        return Document.parse(new JSONObject("""
            {"documentId":"id","title":"Title","revisionId":"r1","tabs":[
              {"tabId":"t.0","title":"Notes","documentTab":{"body":{"content":[
                {"sectionBreak":{}},
                {"paragraph":{"elements":[
                  {"startIndex":1,"textRun":{"content":"A🙂","textStyle":{"bold":true}}},
                  {"startIndex":4,"textRun":{"content":"B\\n"}}]}},
                {"table":{"tableRows":[{"tableCells":[{"content":[
                  {"paragraph":{"elements":[{"startIndex":11,"textRun":{"content":"Cell\\n"}}]}}
                ]}]}]}},
                {"paragraph":{"elements":[{"startIndex":18,"inlineObjectElement":{}},
                    {"startIndex":19,"textRun":{"content":"End\\n"}}]}}
              ]},"headers":{"h":{"content":[{"paragraph":{"elements":[{"textRun":{"content":"Header\\n"}}]}}]}}},
              "childTabs":[{"tabId":"t.1","title":"Child","documentTab":{"body":{"content":[
                {"paragraph":{"elements":[{"startIndex":1,"textRun":{"content":"\\n"}}]}}
              ]}}}]}]}
            """),"Drive title");
    }

    @Test public void missingTitlesKeepDriveNameAndEditableTabIds() throws Exception {
        JSONObject json = new JSONObject("""
            {"documentId":"d","revisionId":"v","tabs":[
                {"tabId":"first","documentTab":{"body":{"content":[
                    {"paragraph":{"elements":[{"startIndex":1,"textRun":{"content":"Hello\\n"}}]}}
                ]}},"childTabs":[{"tabId":"nested","title":"  ","documentTab":{"body":{"content":[
                    {"paragraph":{"elements":[{"startIndex":1,"textRun":{"content":"World\\n"}}]}}
                ]}}}]}]}
            """);
        Document d = Document.parse(json,"Library name");
        assertEquals("Library name",d.title);
        assertEquals("Tab 1",d.parts.get(0).label);
        assertEquals("Tab 1 / Tab 1",d.parts.get(1).label);
        assertEquals("Hello",d.parts.get(0).text.toString());
        d.parts.get(1).change(0,0,"!");
        Cloud.save(d,d.title,(url,method,data) -> {
            assertEquals("POST",method);
            assertEquals("nested",data.getJSONArray("requests").getJSONObject(0).getJSONObject("insertText")
                .getJSONObject("location").getString("tabId"));
            return new JSONObject("{writeControl:{requiredRevisionId:'v2'}}");
        });
        assertEquals("Actual title",Document.parse(json.put("title","Actual title"),"Old name").title);
        assertEquals("Fallback",Document.parse(json.put("title",JSONObject.NULL),"Fallback").title);
    }

    @Test public void trashRequiresDriveConfirmation() throws Exception {
        Cloud.trash("chosen",(url,method,data) -> {
            assertEquals("https://www.googleapis.com/drive/v3/files/chosen?supportsAllDrives=true&fields=trashed",url);
            assertEquals("PATCH",method);
            assertTrue(data.getBoolean("trashed"));
            assertEquals(1,data.length());
            return new JSONObject("{trashed:true}");
        });
        assertThrows(IOException.class,() -> Cloud.trash("chosen",(url,method,data) -> new JSONObject("{trashed:false}")));
    }

    @Test public void shareIncludesTitleAndCompleteSelection() throws Exception {
        String text = Document.clean("\n  Headline\r\nSecond\u0001 line 🙂");
        Document doc = Document.draft(text);
        assertEquals("Headline",doc.title);
        assertEquals("\n  Headline\nSecond line 🙂",text);
        List<String> calls = new ArrayList<>();
        Cloud.save(doc,doc.title,(url,method,data) -> {
            calls.add(method);
            if (calls.size()==1) {
                assertEquals("Headline",data.getString("title"));
                return new JSONObject("{documentId:'id',revisionId:'rev'}");
            }
            assertTrue(url.endsWith("/id:batchUpdate"));
            JSONObject insert = data.getJSONArray("requests").getJSONObject(0).getJSONObject("insertText");
            assertEquals(1,insert.getJSONObject("location").getInt("index"));
            assertEquals(text,insert.getString("text"));
            assertEquals("rev",data.getJSONObject("writeControl").getString("requiredRevisionId"));
            return new JSONObject("{writeControl:{requiredRevisionId:'rev2'}}");
        });
        assertEquals(Arrays.asList("POST","POST"), calls);
        assertEquals("rev2",doc.revision);
        assertEquals(0,doc.batch().getJSONArray("requests").length());
    }

    @Test public void retryUsesSameDocumentAndRetainsPendingEdits() throws Exception {
        Document d = Document.draft("test");
        assertThrows(IOException.class,() -> Cloud.save(d,d.title,(url,method,data) -> {
            if (url.endsWith(":batchUpdate")) throw new IOException();
            return new JSONObject("{documentId:'same', revisionId:'r'}");
        }));
        Cloud.save(d,d.title,(url,method,data) -> {
            assertTrue(url.endsWith("/same:batchUpdate"));
            assertEquals(1,data.getJSONArray("requests").length());
            return new JSONObject("{writeControl:{requiredRevisionId:'r2'}}");
        });
    }

    @Test public void separateStructuresAndCorrectOffsets() throws Exception {
        Document doc = fixture();
        assertEquals(5,doc.parts.size());
        assertEquals("A🙂B",doc.parts.get(0).text.toString());
        assertArrayEquals(new int[]{0,3,0},doc.parts.get(0).styles.get(0));
        assertEquals("Cell",doc.parts.get(1).text.toString());
        assertEquals("End",doc.parts.get(2).text.toString());
        assertEquals("Header",doc.parts.get(3).text.toString());
        assertEquals("Notes / Child",doc.parts.get(4).label);
        doc.parts.get(0).change(1,2,"x");
        doc.parts.get(1).format(0,4,2,true);
        doc.parts.get(2).change(1,0,"!");
        doc.parts.get(3).change(0,0,"!");
        doc.parts.get(4).change(0,0,"Child");
        JSONArray ops = doc.batch().getJSONArray("requests");
        assertEquals("t.1",ops.getJSONObject(0).getJSONObject("insertText").getJSONObject("location").getString("tabId"));
        assertEquals("h",ops.getJSONObject(1).getJSONObject("insertText").getJSONObject("location").getString("segmentId"));
        assertEquals(20,ops.getJSONObject(2).getJSONObject("insertText").getJSONObject("location").getInt("index"));
        JSONObject style = ops.getJSONObject(3).getJSONObject("updateTextStyle");
        assertEquals("underline",style.getString("fields"));
        assertEquals(11,style.getJSONObject("range").getInt("startIndex"));
        JSONObject deletion = ops.getJSONObject(4).getJSONObject("deleteContentRange").getJSONObject("range");
        assertEquals(2,deletion.getInt("startIndex"));
        assertEquals(4,deletion.getInt("endIndex"));
        assertEquals(2,ops.getJSONObject(5).getJSONObject("insertText").getJSONObject("location").getInt("index"));
    }

    @Test public void mergesTypingAndBackspaces() throws Exception {
        Document d = Document.draft("");
        Document.Part p = d.parts.get(0);
        for (int i=0;i<100000;i++) p.change(i,0,"a");
        p.change(99999,1,"b");
        assertEquals(1,p.edits.size());
        p.change(0,100000,"");
        assertEquals(0,p.edits.size());
    }

    @Test public void secondSaveUsesUpdatedSectionPositions() throws Exception {
        Document d = fixture();
        d.parts.get(0).change(0,1,"1234");
        d.parts.get(1).format(0,4,0,true);
        d.committed();
        assertEquals(14,d.parts.get(1).base);
        assertEquals(22,d.parts.get(2).base);
        assertEquals(0,d.parts.get(3).base);
        assertEquals(1,d.parts.get(4).base);
    }

    @Test public void renameOnly() throws Exception {
        Document d = fixture();
        Cloud.save(d,"New",(url,method,data) -> {
            assertEquals("PATCH",method);
            assertEquals("New",data.getString("name"));
            return new JSONObject();
        });
        assertEquals("New",d.title);
    }

    @Test public void unicodeTitle() {
        assertEquals("🙂".repeat(120),Document.shareTitle("🙂".repeat(130)));
    }
}
