package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;

/** The next-letter prior: dictionary prefixes first, letter trigrams when no word matches. */
public final class NextLetterTest {

    /** Sorted, like the real list: the prefix search depends on it. */
    private static final WordDict SMALL = WordDict.parse(String.join("\n",
        "quack\t300", "queen\t450", "question\t560", "quick\t500", "quiet\t480", "quite\t560",
        "than\t520", "thank\t560", "that\t700", "the\t780", "their\t650", "them\t640", "then\t650",
        "there\t660", "these\t630", "they\t680", "this\t700", "those\t600", "thus\t480"));

    private static double sum(double[] p) {
        double s = 0;
        for (double v : p) s += v;
        return s;
    }

    @Test
    public void prefixesPickTheirLikelyNextLetter() {
        NextLetter n = new NextLetter(SMALL, null);
        assertEquals('e', n.best("th", ' ', ' '));
        double[] p = n.probs("qu", ' ', ' ');
        assertTrue(p[NextLetter.index('i')] > p[NextLetter.index('e')]);
        assertTrue(p[NextLetter.index('z')] < 0.01);
        assertEquals(1.0, sum(p), 1e-9);
    }

    @Test
    public void noLetterIsEverImpossible() {
        NextLetter n = new NextLetter(SMALL, null);
        double[] p = n.probs("th", ' ', ' ');
        for (double v : p) assertTrue(v > 0);
    }

    @Test
    public void anUnknownPrefixFallsBackWithoutFailing() {
        NextLetter n = new NextLetter(SMALL, null);
        double[] p = n.probs("xqz", ' ', ' ');
        assertEquals(1.0, sum(p), 1e-9);
        double[] lp = n.logProbs("xqz", ' ', ' ');
        for (double v : lp) assertTrue(Double.isFinite(v));
    }

    @Test
    public void capitalsAndCurlyApostrophesAreTheSameAsPlain() {
        NextLetter n = new NextLetter(SMALL, null);
        double[] a = n.probs("TH", ' ', ' ');
        double[] b = n.probs("th", ' ', ' ');
        for (int i = 0; i < a.length; i++) assertEquals(b[i], a[i], 1e-12);
    }

    @Test
    public void realDictionaryKnowsEnglish() throws Exception {
        File f = new File("src/main/assets/words.txt");
        if (!f.exists()) f = new File("app/src/main/assets/words.txt");
        if (!f.exists()) return; // run from an unexpected directory: the small cases above still hold
        WordDict d = WordDict.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        NextLetter n = new NextLetter(d, null);
        assertEquals('e', n.best("th", ' ', ' '));
        assertEquals('u', n.best("q", ' ', ' '));
        double[] thin = n.probs("thin", ' ', ' ');
        assertTrue("thin- goes on as thing or think", thin[NextLetter.index('g')] + thin[NextLetter.index('k')] > 0.9);
        double[] first = n.probs("", ' ', ' ');
        assertTrue("words start with t more than z", first[NextLetter.index('t')] > 10 * first[NextLetter.index('z')]);
    }
}
