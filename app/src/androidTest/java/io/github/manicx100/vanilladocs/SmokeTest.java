package io.github.manicx100.vanilladocs;

import android.app.*;
import android.content.*;
import android.graphics.pdf.PdfDocument;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs on a fresh debug install with no Google account, GMS or network. */
public final class SmokeTest extends Instrumentation {
    private MainActivity activity;
    private volatile int saves;
    private volatile int trashed;
    private final String sample = "Reading list\nFirst item 🙂";

    private boolean dark;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        dark = args != null && "true".equals(args.getString("dark"));
        start();
    }

    private final class Fake extends Cloud {
        final CountDownLatch loading = new CountDownLatch(1), release = new CountDownLatch(1);
        int requests, opens;
        Fake() { super(activity); }
        @Override boolean connected() { return true; }
        @Override JSONObject list(String query, String page) throws Exception {
            if (++requests == 1) {
                loading.countDown();
                if (!release.await(5,TimeUnit.SECONDS)) throw new AssertionError("Blocked by refresh");
                throw new java.net.UnknownHostException();
            }
            if (!query.isEmpty()) return new JSONObject("{files:[{id:'search',name:'Filtered'}]}");
            return new JSONObject("{files:[{id:'doc',name:'Reading list',modifiedTime:'2026-01-01',capabilities:{canTrash:true}},{id:'other',name:'Shared',capabilities:{canTrash:false}}]}");
        }
        @Override void trash(String id) {
            if (!"doc".equals(id)) throw new AssertionError("Wrong document");
            trashed++;
        }
        @Override Document open(String id, String name, boolean images) throws Exception {
            if (images) return Document.parse(new JSONObject("""
                {"documentId":"doc","revisionId":"v2","tabs":[{"tabId":"t","documentTab":{
                  "inlineObjects":{"i":{"inlineObjectProperties":{"embeddedObject":{
                    "imageProperties":{"contentUri":"https://example.org/i"}}}}},
                  "body":{"content":[{"paragraph":{"elements":[
                    {"startIndex":1,"inlineObjectElement":{"inlineObjectId":"i"}},
                    {"startIndex":2,"textRun":{"content":"Text"}}]}}]}}}]}
                """),name,true);
            opens++;
            Thread.sleep(250);
            return Document.parse(new JSONObject("""
                {"revisionId":"v2","documentId":"doc","tabs":[
                {"tabId":"t.0","documentTab":{"body":{"content":[
                {"paragraph":{"elements":[{"startIndex":1,"textRun":{"content":"First item\\n"}}]}}]}}},
                {"tabId":"t.1","documentTab":{"body":{"content":[
                {"paragraph":{"elements":[{"startIndex":1,"textRun":{"content":"Another ITEM!\\n"}}]}}]}}}]}
                """),name);
        }
        @Override android.graphics.Bitmap image(java.io.File cache,String uri) throws java.io.IOException {
            if (!uri.equals("https://example.org/i")) throw new AssertionError("Wrong image");
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            android.graphics.Bitmap sample = android.graphics.Bitmap.createBitmap(4096,32,android.graphics.Bitmap.Config.ARGB_8888);
            sample.compress(android.graphics.Bitmap.CompressFormat.PNG,100,bytes);
            return Pictures.decode(cache,new java.io.ByteArrayInputStream(bytes.toByteArray()));
        }
        @Override void save(Document d, String title) throws Exception {
            Cloud.save(d,title,(url,method,params) -> {
                if (url.endsWith("/documents")) {
                    if (saves!=0 || !title.equals("Reading list")) throw new Exception("Incorrect title");
                    return new JSONObject("{documentId:'doc',revisionId:'v1'}");
                }
                JSONObject insert = params.getJSONArray("requests").getJSONObject(0).getJSONObject("insertText");
                if (!insert.getString("text").equals(saves==0 ? sample : "!")) throw new Exception("Incorrect body");
                if (saves==1 && insert.getJSONObject("location").getInt("index")!=11) throw new Exception("Bad offset");
                saves++;
                return new JSONObject("{writeControl:{requiredRevisionId:'v2'}}");
            });
        }
        @Override void export(String id, OutputStream out) throws Exception {
            PdfDocument pdf = new PdfDocument();
            try {
                pdf.finishPage(pdf.startPage(new PdfDocument.PageInfo.Builder(360,480,1).create()));
                pdf.writeTo(out);
            } finally {
                pdf.close();
            }
        }
    }

    private Object field(String key) {
        try {
            Field f = MainActivity.class.getDeclaredField(key);
            f.setAccessible(true);
            return f.get(activity);
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    private void action(Runnable click) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> {
            try { click.run(); } catch (Throwable e) { failure.set(e); }
        });
        if (failure.get()!=null) throw new AssertionError(failure.get());
        for (int i=0;i<100;i++) {
            waitForIdleSync();
            if (Boolean.FALSE.equals(field("busy"))) return;
            SystemClock.sleep(30);
        }
        throw new AssertionError("Timed out");
    }

    private void tap(String label) {
        View content = activity.getWindow().getDecorView();
        java.util.ArrayList<View> matches = new java.util.ArrayList<>();
        content.findViewsWithText(matches,label,View.FIND_VIEWS_WITH_TEXT);
        for (View v:matches) if (v instanceof Button && v.performClick()) return;
        throw new AssertionError("Button missing: "+label);
    }

    private void control(String label) {
        java.util.ArrayList<View> matches = new java.util.ArrayList<>();
        activity.getWindow().getDecorView().findViewsWithText(matches,label,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        for (View v:matches) if (v.isShown() && v.performClick()) return;
        throw new AssertionError("Control missing: "+label);
    }

    private void search(String term, String count) {
        action(() -> ((EditText)activity.getCurrentFocus()).setText(term));
        for (int i=0;i<100;i++) {
            AtomicReference<Boolean> found = new AtomicReference<>(false);
            runOnMainSync(() -> {
                java.util.ArrayList<View> views = new java.util.ArrayList<>();
                activity.getWindow().getDecorView().findViewsWithText(views,count,View.FIND_VIEWS_WITH_TEXT);
                found.set(!views.isEmpty());
            });
            if (found.get()) return;
            SystemClock.sleep(20);
        }
        throw new AssertionError("No search result: "+count);
    }

    private void checkHit(String expected, int start) {
        Editor editor = (Editor)field("editor");
        android.text.Editable text = editor.getText();
        android.text.style.BackgroundColorSpan[] spans =
            text.getSpans(0,text.length(),android.text.style.BackgroundColorSpan.class);
        if (!expected.contentEquals(text) || spans.length!=1 || text.getSpanStart(spans[0])!=start)
            throw new AssertionError("Unexpected section or highlight");
    }

    private GridView library() {
        LinearLayout screen = (LinearLayout)field("screen");
        for (int i=0;i<screen.getChildCount();i++)
            if (screen.getChildAt(i) instanceof GridView list) return list;
        throw new AssertionError("Library missing");
    }

    private void awaitRefresh() throws Exception {
        ((ExecutorService)field("lists")).submit(() -> {}).get(5,TimeUnit.SECONDS);
        waitForIdleSync();
        ((ExecutorService)field("io")).submit(() -> {}).get(5,TimeUnit.SECONDS);
        waitForIdleSync();
    }

    private void checkCache(Fake fake) throws Exception {
        JSONArray seed = new JSONArray("[{id:'cached',name:'Cached title'}]");
        fake.remember(seed,fake.session());
        if (!new Cloud(activity).recent().getJSONObject(0).getString("id").equals("cached"))
            throw new AssertionError("Could not restore recent documents");
        action(() -> tap("Try the editor"));
        action(() -> tap("Back"));
        if (!fake.loading.await(3,TimeUnit.SECONDS)) throw new AssertionError("Refresh missing");
        ((ExecutorService)field("io")).submit(() -> {}).get(3,TimeUnit.SECONDS);
        waitForIdleSync();
        action(() -> {
            if (library().getCount()!=1 || (boolean)field("busy")) throw new AssertionError("Cached list blocked");
        });
        fake.release.countDown();
        awaitRefresh();
        action(() -> {
            if (library().getCount()!=1) throw new AssertionError("Offline cache lost");
            control("Refresh");
        });
        awaitRefresh();
        action(() -> {
            if (library().getCount()!=2) throw new AssertionError("Refresh did not replace cache");
            java.util.ArrayList<View> views = new java.util.ArrayList<>();
            activity.getWindow().getDecorView().findViewsWithText(views,"Search by title",View.FIND_VIEWS_WITH_TEXT);
            views.get(0).performClick();
            ((EditText)activity.getCurrentFocus()).setText("Filtered");
            control("Search");
        });
        awaitRefresh();
        action(() -> {
            if (library().getCount()!=1) throw new AssertionError("Filtered results missing");
            ((EditText)activity.getCurrentFocus()).setText("");
            control("Search");
            if (library().getCount()!=2) throw new AssertionError("Search overwrote recent documents");
        });
        awaitRefresh();
        if (fake.recent().length()!=2) throw new AssertionError("First page not persisted");
    }

    private void checkOpens(Fake fake) throws Exception {
        float density = activity.getResources().getDisplayMetrics().density;
        action(() -> {
            GridView grid = library();
            int columns = grid.getNumColumns();
            if (grid.getTop() > 110*density || grid.getChildAt(0).getHeight() < 48*density-1)
                throw new AssertionError("Library header or touch target");
            if (grid.getWidth() >= 570*density && columns < 2 || grid.getWidth() < 540*density && columns != 1)
                throw new AssertionError("Unexpected columns: "+columns);
        });
        StringBuilder metrics = new StringBuilder();
        for (int i=0;i<7;i++) {
            long start = SystemClock.elapsedRealtime();
            action(() -> library().performItemClick(library().getChildAt(0),0,0));
            metrics.append(SystemClock.elapsedRealtime()-start).append("ms ");
            action(() -> {
                Editor editor = (Editor)field("editor");
                if (editor != null && editor.getCurrentTextColor() != (dark ? 0xffffffff : 0xff173b34))
                    throw new AssertionError("Incorrect editor text colour");
                if (editor == null || editor.getHeight() < 48*density || fake.opens != 1)
                    throw new AssertionError("Editor missing, too short or downloaded again");
                tap("Back");
            });
            awaitRefresh();
            metrics.append(new java.io.File("/proc/self/fd").list().length).append("fd ");
        }
        android.util.Log.i("VDbench",metrics+" pss="+Debug.getPss()+" alloc="+Debug.getRuntimeStat("art.gc.bytes-allocated"));
        action(() -> control("Refresh"));
        awaitRefresh();
        action(() -> {
            library().performItemClick(library().getChildAt(0),0,0);
            if (field("opening")==null) throw new AssertionError("Refresh reused stale body");
            tap("Back");
        });
        awaitRefresh();
        action(() -> {
            if (library().getCount()!=2 || field("editor")!=null) throw new AssertionError("Cancelled open");
        });
    }

    private void toggleImages() {
        action(() -> control("Account"));
        action(() -> {
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                Button settings = root.findViewById(android.R.id.button3);
                if (settings != null && settings.performClick()) return;
            }
            throw new AssertionError("Missing settings");
        });
        action(() -> {
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                Button apply = root.findViewById(android.R.id.button1);
                if (apply == null) continue;
                java.util.ArrayList<View> views = new java.util.ArrayList<>();
                root.findViewsWithText(views,"Show images",View.FIND_VIEWS_WITH_TEXT);
                View row = views.get(0);
                ((ListView)row.getParent()).performItemClick(row,1,1);
                apply.performClick();
                return;
            }
            throw new AssertionError("Missing image setting");
        });
    }

    private void checkImages() throws Exception {
        if ((boolean)field("images")) throw new AssertionError("Images enabled by default");
        java.io.File cache = activity.getCacheDir();
        int before = new java.io.File("/proc/self/fd").list().length;
        for (int i=0;i<20;i++) {
            try {
                Pictures.decode(cache,new java.io.ByteArrayInputStream(new byte[]{1,2,3}));
                throw new AssertionError("Invalid image accepted");
            } catch (java.io.IOException expected) { }
        }
        if (cache.list((dir,name) -> name.startsWith("image-")).length != 0)
            throw new AssertionError("Image left in cache");
        android.util.Log.i("VDimages","Failed decodes fd "+before+" to "+new java.io.File("/proc/self/fd").list().length);
        toggleImages();
        action(() -> library().performItemClick(library().getChildAt(0),0,0));
        AtomicReference<View> child = new AtomicReference<>();
        for (int n=0;n<100;n++) {
            runOnMainSync(() -> child.set(((FrameLayout)field("picture")).getChildAt(0)));
            if (child.get() instanceof ImageView) break;
            SystemClock.sleep(20);
        }
        action(() -> {
            ImageView image = (ImageView)((FrameLayout)field("picture")).getChildAt(0);
            if (((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap().getWidth()!=2048)
                throw new AssertionError("Wrong image size");
            control("Find in document");
        });
        search("Text","1 / 1");
        action(() -> {
            checkHit("Text",0);
            control("Close find");
            if (!((Editor)field("editor")).isShown() || (boolean)field("dirty")) throw new AssertionError("Image navigation");
            tap("Back");
        });
        toggleImages();
    }

    private void chooseTrash(boolean confirm) {
        action(() -> {
            ViewGroup row = (ViewGroup)library().getChildAt(0);
            row.getChildAt(1).performClick();
        });
        action(() -> {
            int which = confirm ? android.R.id.button1 : android.R.id.button2;
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                View button = root.findViewById(which);
                if (button != null && button.performClick()) return;
            }
            throw new AssertionError("Missing confirmation");
        });
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            getTargetContext().getSharedPreferences("display",0).edit().clear().putBoolean("dark",dark).apply();
            activity = (MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                .setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Field cloud = MainActivity.class.getDeclaredField("cloud");
            cloud.setAccessible(true);
            Fake fake = new Fake();
            fake.store("test",sample);
            if (!sample.equals(fake.read("test"))) throw new AssertionError("Keystore");
            cloud.set(activity,fake);
            checkCache(fake);

            checkOpens(fake);
            checkImages();
            action(() -> callActivityOnNewIntent(activity,new Intent(Intent.ACTION_PROCESS_TEXT)
                .putExtra(Intent.EXTRA_PROCESS_TEXT,sample).setType("text/plain")));
            if (saves!=1) throw new AssertionError("Automatic save");
            action(() -> tap("Back"));
            awaitRefresh();
            action(() -> {
                GridView list = library();
                list.performItemClick(list.getChildAt(0),0,0);
            });
            action(() -> {
                Editor editor = (Editor)field("editor");
                if (!"Reading list".contentEquals(((EditText)field("title")).getText())) throw new AssertionError("Missing Drive name");
                editor.append("!");
                if (((android.util.LruCache<?,?>)field("bodies")).size()!=0)
                    throw new AssertionError("Edited document still cached");
                editor.setSelection(0,5);
                editor.toggle(0);
                control("Find in document");
            });
            search("missing","No matches");
            search("item!","1 / 2");
            action(() -> {
                checkHit("First item!",6);
                control("Next match");
            });
            action(() -> {
                checkHit("Another ITEM!",8);
                control("Previous match");
            });
            action(() -> {
                checkHit("First item!",6);
                control("Close find");
                Editor editor = (Editor)field("editor");
                if (editor.getText().getSpans(0,11,android.text.style.BackgroundColorSpan.class).length!=0)
                    throw new AssertionError("Highlight left after closing");
                if (editor.getText().getSpans(0,5,android.text.style.StyleSpan.class).length!=1)
                    throw new AssertionError("Search lost formatting");
                tap("Save");
            });
            if (saves!=2) throw new AssertionError("Manual save");
            action(() -> control("Find in document"));
            search("ITEM!","1 / 2");
            action(() -> {
                control("Previous match");
                checkHit("Another ITEM!",8);
                control("Close find");
                if ((boolean)field("dirty")) throw new AssertionError("Search changed saved content");
            });
            action(() -> tap("Layout"));
            action(() -> ((Dialog)field("preview")).dismiss());
            action(() -> tap("Back"));
            awaitRefresh();
            chooseTrash(false);
            if (trashed!=0) throw new AssertionError("Cancelled trash");
            chooseTrash(true);
            if (trashed!=1) throw new AssertionError("Trash count");
            awaitRefresh();
            JSONArray remaining = fake.recent();
            if (remaining.length()!=1 || !"other".equals(remaining.getJSONObject(0).getString("id")))
                throw new AssertionError("Trashed document cached");
            String old = fake.session();
            fake.disconnect();
            fake.remember(remaining,old);
            if (fake.recent().length()!=0) throw new AssertionError("Stale cache after disconnect");
            action(() -> {
                GridView list = library();
                if (list.getCount()!=1 || ((ViewGroup)list.getChildAt(0)).getChildAt(1).isShown())
                    throw new AssertionError("Shared document or permissions");
            });
            action(activity::finish);
            report.putString("stream","Smoke test passed\n");
            finish(Activity.RESULT_OK,report);
        } catch (Throwable e) {
            report.putString("stream",android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED,report);
        }
    }
}
