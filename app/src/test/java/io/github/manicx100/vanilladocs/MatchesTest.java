package io.github.manicx100.vanilladocs;

import org.junit.Test;
import static org.junit.Assert.*;

public class MatchesTest {
    @Test public void literalUnicodeAndOffsets() {
        Matches matches = new Matches(new String[]{"🙂CAFÉ.* caféxx","café.*"},"café.*");
        assertEquals(2,matches.count());
        assertEquals(2,matches.start());
        assertEquals(8,matches.end());
        matches.move(-1);
        assertEquals(1,matches.section());
        assertEquals(2,matches.number());
        matches.move(1);
        assertEquals(0,matches.section());
        assertEquals(1,matches.number());
    }

    @Test public void emptyOrCrossSectionQueryHasNoHits() {
        String[] parts = {"Hello","world"};
        assertEquals(0,new Matches(parts,"").count());
        assertEquals(0,new Matches(parts,"ow").count());
        assertEquals(0,new Matches(parts,"[").count());
    }

    @Test public void manyNonOverlappingResults() {
        Matches matches = new Matches(new String[]{"a".repeat(100001)},"aa");
        assertEquals(50000,matches.count());
        matches.move(-1);
        assertEquals(99998,matches.start());
        assertEquals(100000,matches.end());
    }
}
