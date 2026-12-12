package io.github.manicx100.vanilladocs;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Non-overlapping literal matches, in document order and Android UTF-16 offsets. */
final class Matches {
    private int[] offsets = new int[48];
    private int size, index;

    Matches(String[] sections, String query) {
        if (query.isEmpty()) return;
        Pattern literal = Pattern.compile(query,Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Matcher matcher = literal.matcher("");
        for (int i=0; i<sections.length; i++) {
            if (Thread.currentThread().isInterrupted()) return;
            matcher.reset(sections[i]);
            while (matcher.find()) {
                if (size*3 == offsets.length) {
                    if (Thread.currentThread().isInterrupted()) return;
                    offsets = Arrays.copyOf(offsets,offsets.length*2);
                }
                offsets[size*3] = i;
                offsets[size*3+1] = matcher.start();
                offsets[size*3+2] = matcher.end();
                size++;
            }
        }
    }

    int count() { return size; }
    int number() { return index+1; }
    int section() { return offsets[index*3]; }
    int start() { return offsets[index*3+1]; }
    int end() { return offsets[index*3+2]; }

    void move(int step) {
        if (size > 0) index = (index + step + size) % size;
    }
}
