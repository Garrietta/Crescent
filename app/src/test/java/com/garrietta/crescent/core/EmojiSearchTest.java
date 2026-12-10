package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.junit.Test;

public class EmojiSearchTest {

    private static final String SMALL = "# header\n"
            + "😀\t0\tgrinning face,grinning,smile,happy\n"
            + "😂\t0\tface with tears of joy,joy,tears,lol,laugh\n"
            + "🐶\t2\tdog face,dog,pet\n"
            + "🌭\t3\thot dog\n"
            + "❤️\t7\tred heart,heart,love\n"
            + "🇯🇵\t8\tjapan,flag\n";

    @Test
    public void parsesCategoriesInOrder() {
        EmojiSearch s = EmojiSearch.parse(SMALL, null);
        assertEquals(6, s.size());
        assertEquals(List.of("😀", "😂"), s.category(0));
        assertEquals(List.of("🐶"), s.category(2));
        assertEquals(5, s.categories().length);
        assertEquals("dog face", s.name("🐶"));
    }

    @Test
    public void filtersWhatCannotBeDrawn() {
        EmojiSearch s = EmojiSearch.parse(SMALL, e -> !e.equals("🇯🇵"));
        assertEquals(5, s.size());
        assertTrue(s.search("japan", 5).isEmpty());
    }

    @Test
    public void ownNameAndWholeWordsRankFirst() {
        EmojiSearch s = EmojiSearch.parse(SMALL, null);
        List<String> dog = s.search("dog", 5);
        assertEquals("🐶", dog.get(0)); // "dog face" (its name starts with it) over "hot dog"
        assertTrue(dog.contains("🌭"));
        assertEquals("😂", s.search("lol", 5).get(0));
        assertEquals("❤️", s.search("love", 5).get(0));
    }

    @Test
    public void everyTermMustMatch() {
        EmojiSearch s = EmojiSearch.parse(SMALL, null);
        assertEquals(List.of("😂"), s.search("tears joy", 5));
        assertTrue(s.search("happy dog", 5).isEmpty());
        assertEquals(List.of("😀"), s.search("gri", 5)); // prefix while typing
    }

    @Test
    public void shortFragmentsDontMatchInsideWords() {
        EmojiSearch s = EmojiSearch.parse(SMALL, null);
        assertFalse(s.search("og", 5).contains("🐶")); // two letters must start a word
        assertTrue(s.search("app", 5).contains("😀"));  // three can sit inside ("happy")
    }

    @Test
    public void realAssetSearchesWell() throws Exception {
        Path p = Paths.get("src/main/assets/emoji.tsv");
        if (!Files.exists(p)) return;
        EmojiSearch s = EmojiSearch.parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8), null);
        assertTrue(s.size() > 1500);
        assertEquals(9, s.categories().length);
        assertEquals("👍", s.search("thumbs up", 3).get(0));
        assertTrue(s.search("fire", 3).contains("🔥"));
        assertTrue(s.search("pizza", 3).contains("🍕"));
        assertTrue(s.search("japan", 3).contains("🇯🇵"));
        assertTrue(s.search("lol", 4).contains("😂"));
    }
}
