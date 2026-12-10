package com.garrietta.crescent.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.Test;

/** Next-word predictions, learned phrases, shortcuts and Gboard's dictionary format. */
public final class PhrasesTest {

    private static Phrases seeded() {
        Phrases p = new Phrases();
        p.loadSeed("# test\nthank\tyou\t700\nthank\tgod\t600\nlet me\tknow\t700\nlet me\tgo\t650\nlet\tme\t700\nlet\tus\t650\n");
        return p;
    }

    @Test
    public void theBuiltInTableWorksFromDayOne() {
        Phrases p = seeded();
        assertEquals("you", p.predict("", "thank", "", 3).get(0));
        assertEquals("know", p.predict("let", "me", "", 3).get(0));
        assertEquals("go", p.predict("let", "me", "g", 3).get(0));
    }

    @Test
    public void ownHabitsComeFirst() {
        Phrases p = seeded();
        for (int i = 0; i < 4; i++) p.learn("", "thank", "goodness", 1);
        assertEquals("goodness", p.predict("", "thank", "", 3).get(0));
        assertTrue(p.predict("", "thank", "", 3).contains("you"));
    }

    @Test
    public void aClearHabitBecomesAPhrase() {
        Phrases p = seeded();
        assertNull("the built-in table alone never makes a phrase", p.phrase("", "let"));
        for (int i = 0; i < 4; i++) {
            p.learn("", "let", "me", 1);
            p.learn("let", "me", "know", 1);
        }
        assertEquals("me know", p.phrase("", "let"));
        // a mixed habit is not clear enough
        Phrases q = new Phrases();
        for (int i = 0; i < 3; i++) {
            q.learn("", "see", "you", 1);
            q.learn("see", "you", "soon", 1);
            q.learn("see", "you", "later", 1);
            q.learn("see", "you", "tomorrow", 1);
        }
        assertNull(q.phrase("", "see"));
    }

    @Test
    public void contextReadsTheWordsBeforeTheCursor() {
        assertArrayEquals(new String[]{"let", "me"}, Phrases.context("Please let me "));
        assertArrayEquals(new String[]{Phrases.START, "thanks"}, Phrases.context("Done. Thanks "));
        assertArrayEquals(new String[]{"", Phrases.START}, Phrases.context("All done. "));
        assertArrayEquals(new String[]{"", Phrases.START}, Phrases.context(""));
        assertArrayEquals(new String[]{"", "yes"}, Phrases.context("well yes, "));
        assertArrayEquals(new String[]{Phrases.START, "on"}, Phrases.context("hi\non "));
    }

    @Test
    public void sentenceStartsAreLearnedToo() {
        Phrases p = new Phrases();
        for (int i = 0; i < 3; i++) p.learn("", Phrases.START, "hey", 1);
        assertEquals("hey", p.predict("", Phrases.START, "", 1).get(0));
    }

    @Test
    public void shortcutsExpand() {
        Phrases p = new Phrases();
        p.putShortcut("omw", "on my way");
        assertEquals("on my way", p.expand("OMW"));
        assertNull(p.expand("om"));
    }

    @Test
    public void gboardDictionaryParses() {
        String txt = "# Gboard Dictionary version:2\n# Gboard Dictionary format:shortcut\tword\tlanguage_tag\tpos_tag\n"
            + "\tGarrietta\ten-US\t\nomw\ton my way\ten-US\t\n\tsee you soon\ten-US\t\n";
        Phrases.Imported im = Phrases.parseGboard(txt);
        assertEquals(1, im.words.size());
        assertEquals("Garrietta", im.words.get(0));
        assertEquals("on my way", im.shortcuts.get("omw"));
        assertEquals("see you soon", im.phrases.get(0));
    }

    @Test
    public void savesAndLoads() {
        Phrases p = new Phrases();
        p.learn("let", "me", "know", 3);
        p.putShortcut("brb", "be right back");
        Phrases q = new Phrases();
        q.load(p.save());
        assertEquals("know", q.predict("let", "me", "", 1).get(0));
        assertEquals("be right back", q.expand("brb"));
    }

    @Test
    public void importedPhrasesAreLearned() {
        Phrases p = new Phrases();
        p.learnPhrase("talk to you later", 5);
        assertEquals("you later", p.phrase("", "to"));
    }

    @Test
    public void realTableKnowsEnglish() throws Exception {
        File f = new File("src/main/assets/phrases.tsv");
        if (!f.exists()) f = new File("app/src/main/assets/phrases.tsv");
        if (!f.exists()) return;
        Phrases p = new Phrases();
        p.loadSeed(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        List<String> after = p.predict("", "thank", "", 3);
        assertEquals("you", after.get(0));
        assertTrue(p.predict("on", "my", "", 3).contains("way"));
    }
}
