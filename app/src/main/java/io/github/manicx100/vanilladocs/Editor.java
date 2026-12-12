package io.github.manicx100.vanilladocs;

import android.content.Context;
import android.graphics.Typeface;
import android.text.*;
import android.text.style.*;
import android.widget.*;
import java.util.*;

final class Editor extends EditText {
    private final Map<Document.Part, SpannableString> buffers = new HashMap<>();
    private Document.Part part;
    private final Runnable changed;

    Editor(Context context, Runnable changed) {
        super(context);
        this.changed = changed;
        setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES |
            InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        setFilters(new InputFilter[]{(src,start,end,dest,dstart,dend) -> {
            for (int i = start; i < end; i++) {
                char c = src.charAt(i);
                if ((c < 32 && c != '\t' && c != '\n') || (c >= 0xe000 && c <= 0xf8ff))
                    return Document.clean(src.subSequence(start,end).toString());
            }
            return null;
        }});
        setHint("Start writing…");
        setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        setLineSpacing(0, 1.28f);
        setHorizontallyScrolling(false);
    }

    void show(Document.Part next) {
        if (next == part) return;
        if (part != null) buffers.put(part, new SpannableString(getText()));
        part = null;
        SpannableString value = buffers.remove(next);
        if (value == null) {
            value = new SpannableString(next.text);
            for (int[] s : next.styles) apply(value,s[0],Math.min(value.length(),s[1]),s[2]);
        }
        setText(value);
        setSelection(0);
        part = next;
    }

    // Only visited sections have live edit buffers. Include unsaved text in Find.
    String[] snapshot(Document doc) {
        String[] values = new String[doc.parts.size()];
        for (int i=0; i<values.length; i++) {
            Document.Part p = doc.parts.get(i);
            CharSequence buffer = p == part ? getText() : buffers.get(p);
            values[i] = (buffer == null ? p.text : buffer).toString();
        }
        return values;
    }

    private static void apply(Spannable text, int start, int end, int kind) {
        if (end <= start) return;
        Object span = switch (kind) {
            case 0 -> new StyleSpan(Typeface.BOLD);
            case 1 -> new StyleSpan(Typeface.ITALIC);
            case 2 -> new UnderlineSpan();
            default -> new StrikethroughSpan();
        };
        text.setSpan(span,start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    void toggle(int kind) {
        int a = Math.min(getSelectionStart(),getSelectionEnd()), b = Math.max(getSelectionStart(),getSelectionEnd());
        if (a < 0 || a == b) {
            Toast.makeText(getContext(),"Select text to format it",Toast.LENGTH_SHORT).show();
            return;
        }
        Editable text = getText();
        boolean enable = true;
        for (Object span : text.getSpans(a,b,CharacterStyle.class)) {
            if (!(kind == 0 && span instanceof StyleSpan s && s.getStyle() == Typeface.BOLD)
                && !(kind == 1 && span instanceof StyleSpan italic && italic.getStyle() == Typeface.ITALIC)
                && !(kind == 2 && span instanceof UnderlineSpan)
                && !(kind == 3 && span instanceof StrikethroughSpan)) continue;
            int start = text.getSpanStart(span), end = text.getSpanEnd(span);
            if (start <= a && end >= b) enable = false;
            text.removeSpan(span);
            apply(text,start,a,kind);
            apply(text,b,end,kind);
        }
        if (enable) apply(text,a,b,kind);
        part.format(a,b,kind,enable);
        changed.run();
    }

    @Override protected void onTextChanged(CharSequence s, int start, int before, int count) {
        super.onTextChanged(s,start,before,count);
        if (part == null) return;
        part.change(start,before,s.subSequence(start,start+count).toString());
        changed.run();
    }
}
