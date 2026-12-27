package com.fongmi.android.tv.model;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PageRequestTest {

    private long revision = 1;
    private final PageRequest page = new PageRequest(() -> revision);

    @Test
    public void theAnswerToWhatWasAskedLastIsShown() {
        Object answer = new Object();
        int request = page.ask();
        assertTrue(page.isOpen());
        assertTrue(page.answered(request, answer));
        assertFalse(page.isOpen());
        assertTrue(page.isCurrent(answer));
        assertFalse(page.isCurrent(new Object()));
        assertFalse(page.isCurrent(null));
    }

    @Test
    public void anAnswerThatAnotherRequestHasOvertakenIsDropped() {
        int first = page.ask(), second = page.ask();
        assertFalse(page.answered(first, new Object()));
        assertTrue("The one asked last is still waited for", page.isOpen());
        assertTrue(page.answered(second, new Object()));
    }

    /** What LiveData still holds for a page in the background, or gives again to one made anew. */
    @Test
    public void anAnswerNotShownYetIsVoidOnceSomethingElseIsAsked() {
        Object answer = new Object();
        page.answered(page.ask(), answer);
        int later = page.ask();
        assertFalse(page.isCurrent(answer));
        // The same object can answer both: "no answer" is one for all.
        page.answered(later, answer);
        assertTrue(page.isCurrent(answer));
    }

    @Test
    public void anAnswerOfAnotherConfigurationIsNotShown() {
        Object answer = new Object();
        int request = page.ask();
        page.answered(request, answer);
        revision++;
        assertFalse("Come, but not shown before the configuration changed", page.isCurrent(answer));
        request = page.ask();
        revision++;
        page.answered(request, answer);
        assertFalse("Asked before the configuration changed", page.isCurrent(answer));
    }

    @Test
    public void aRequestThatIsCalledOffIsNeitherOpenNorAnswered() {
        Object answer = new Object();
        int request = page.ask();
        page.cancel();
        assertFalse(page.isOpen());
        assertFalse(page.answered(request, answer));
        page.answered(page.ask(), answer);
        page.cancel();
        assertFalse(page.isCurrent(answer));
    }
}
