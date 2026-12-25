package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Corrections that use more than spelling: where the taps landed, the words before, a missing space. */
public class CorrectorContextTest {
    private static final WordDict DICT = load();
    private final Corrector c = new Corrector(DICT);

    private static WordDict load() {
        try {
            File f = new File("src/main/assets/words.txt");
            if (!f.exists()) f = new File("app/src/main/assets/words.txt");
            return WordDict.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String fix(String w) {
        Corrector.Candidate b = c.autocorrect(w);
        return b == null ? null : b.word;
    }

    @Test
    public void twoWordsRunTogetherComeApart() {
        assertEquals("in the", fix("inthe"));
        assertEquals("of the", fix("ofthe"));
        assertEquals("a lot", fix("alot"));
        assertEquals("I have", fix("ihave"));
    }

    @Test
    public void realWordsStayWhole() {
        for (String w : new String[]{"into", "without", "today", "maybe", "nothing", "inside", "cannot", "online", "however", "another",
                "island", "overall", "forget", "inform", "begin", "asking", "whatnot", "brine", "defiantly", "gonna", "kinda", "dunno"})
            assertNull(w, fix(w));
    }

    @Test
    public void aTypoWithOneClearAnswerIsNotSplit() {
        assertEquals("the", fix("teh"));
        assertEquals("because", fix("becuase"));
        assertEquals("tomorrow", fix("tomorow"));
        assertEquals("definitely", fix("definately"));
        assertEquals("restaurant", fix("restaraunt"));
    }

    @Test
    public void misspellingsTheWordListTakesForWordsAreFixed() {
        String[] pairs = {"definately", "definitely", "seperate", "separate", "recieve", "receive", "thier", "their",
                "untill", "until", "occured", "occurred", "wich", "which", "happend", "happened", "atleast", "at least"};
        for (int i = 0; i < pairs.length; i += 2) assertEquals(pairs[i + 1], fix(pairs[i]));
    }

    @Test
    public void whereATapLandedDecidesBetweenNeighbours() {
        // "gome": home and come are both one neighbour away; the first tap was almost on h
        Corrector.Taps nearH = (i, ch) -> i == 0 && ch == 'h' ? 0.22 : 1;
        assertEquals("home", c.autocorrect("gome", nearH, null).word);
    }

    @Test
    public void theWordsBeforeDecideBetweenLikelyWords() {
        Corrector.Context afterGood = w -> w.equals("morning") ? 1 : 0;
        assertEquals("morning", c.autocorrect("mornng", null, afterGood).word);
        // "fir": a real word, but rare next to "for" one slip away
        Corrector.Context thanks = w -> w.equals("for") ? 1 : 0;
        assertEquals("for", c.autocorrect("fir", null, thanks).word);
    }

    @Test
    public void contextNeverForcesAFarFetchedWord() {
        Corrector.Context wild = w -> w.equals("elephant") ? 1 : 0;
        Corrector.Candidate b = c.autocorrect("telephne", null, wild);
        assertEquals("telephone", b.word);
    }

    @Test
    public void oneWordIsCorrectedWellInsideAFrame() {
        String[] words = {"thnaks", "becuase", "recieve", "tommorrow", "seperate", "wierd", "acommodate", "goverment", "beleive", "neccessary"};
        for (int i = 0; i < 40; i++) for (String w : words) c.autocorrect(w); // warm up
        long t = System.nanoTime();
        for (int i = 0; i < 20; i++) for (String w : words) c.autocorrect(w);
        double ms = (System.nanoTime() - t) / 1e6 / 200;
        assertTrue(ms + " ms per word", ms < 12);
    }
}
