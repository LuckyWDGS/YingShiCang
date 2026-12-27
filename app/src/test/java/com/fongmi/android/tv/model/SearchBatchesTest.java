package com.fongmi.android.tv.model;

import com.fongmi.android.tv.bean.Result;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SearchBatchesTest {

    /** Five sources answer while a title covers the results: the page used to be given the fifth alone. */
    @Test
    public void everyAnswerThatCameBehindATitleIsThereOnReturn() {
        SearchBatches batches = new SearchBatches();
        List<Result> sent = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Result batch = new Result();
            sent.add(batch);
            batches.add(batch);
        }
        assertEquals(5, batches.size());
        assertEquals("in the order they came", sent, batches.take());
        assertTrue("and once only", batches.take().isEmpty());
        assertEquals(0, batches.size());
    }

    @Test
    public void anotherSearchStartsWithoutTheOldAnswers() {
        SearchBatches batches = new SearchBatches();
        batches.add(new Result());
        batches.clear();
        Result fresh = new Result();
        batches.add(fresh);
        assertEquals(List.of(fresh), batches.take());
    }
}
