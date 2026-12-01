package edu.ustc.classroom.android;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class NotificationCursorTest {
    private NotificationBatch.Notice notice(long sequence) {
        return new NotificationBatch.Notice(sequence, 7, "RESPONSE", "LATER", "测试课堂");
    }
    private NotificationCursor initialized() {
        var inbox = new NotificationCursor();
        var read = inbox.beginRead();
        var baseline = inbox.received(read, new NotificationBatch(-1, 20, List.of(), false));
        assertTrue(inbox.complete(baseline, true));
        return inbox;
    }
    private NotificationBatch nextPage(NotificationCursor inbox) {
        var read = inbox.beginRead();
        return inbox.received(read, new NotificationBatch(read.after(), 21, List.of(notice(21)), false));
    }

    @Test public void returningToForegroundRetriesAnUnpresentedPage() {
        var inbox = initialized();
        var first = nextPage(inbox);
        assertFalse(inbox.complete(first, false));
        assertEquals(20, inbox.beginRead().after());
    }

    @Test public void initialPendingRequestsAreRetriedUntilShownAndThenResumeAfterTheirLastSequence() {
        var inbox = new NotificationCursor();
        var request = new NotificationBatch.Notice(9, 7, "REQUEST", "REPEAT", "测试课堂");
        var first = inbox.received(inbox.beginRead(), new NotificationBatch(-1, 9, List.of(request), false));
        assertFalse(inbox.complete(first, false));
        var retry = inbox.beginRead();
        assertEquals(-1, retry.after());
        var delivered = inbox.received(retry, new NotificationBatch(-1, 9, List.of(request), false));
        assertTrue(inbox.complete(delivered, true));
        assertEquals(9, inbox.beginRead().after());
    }

    @Test public void catchUpPagesDoNotReplayHistoricResponsesOrAcceptAnUnrelatedCursor() {
        assertThrows(IllegalArgumentException.class, () -> new NotificationBatch(-1, 21, List.of(notice(21)), false));
        var request = new NotificationBatch.Notice(9, 7, "REQUEST", "REPEAT", "测试课堂");
        assertThrows(IllegalArgumentException.class, () -> new NotificationBatch(-1, 10, List.of(request), false));
        assertThrows(IllegalArgumentException.class, () -> new NotificationBatch(-1, 9, List.of(request), true));
    }
    @Test public void studentCatchUpAcceptsClassroomAndBothCheckKinds() {
        var start = new NotificationBatch.Notice(1, 7, "LESSON", "LIVE", "测试课堂");
        var check = new NotificationBatch.Notice(2, 7, "CHECK", "UNDERSTANDING", "测试课堂");
        var exit = new NotificationBatch.Notice(3, 7, "CHECK", "EXIT", "测试课堂");
        assertEquals(List.of(start, check, exit), new NotificationBatch(-1, 3, List.of(start, check, exit), false).items());
        assertTrue(start.opensClassroom());
        assertEquals("老师发起了随堂理解检查", check.title());
        assertEquals("老师发起了课末回顾", exit.title());
        assertThrows(IllegalArgumentException.class, () -> new NotificationBatch.Notice(4, 7, "CHECK", "OTHER", "测试课堂"));
    }

    @Test public void aFreshSessionResumesFromTheLastPresentedSequence() {
        var saved = new java.util.concurrent.atomic.AtomicLong(20);
        var before = new NotificationCursor();
        before.remember(saved.get(), saved::set);
        assertFalse(before.complete(nextPage(before), false));
        var reopened = new NotificationCursor();
        reopened.remember(saved.get(), saved::set);
        assertTrue(reopened.complete(nextPage(reopened), true));
        assertEquals(21, saved.get());
        var nextSession = new NotificationCursor();
        nextSession.remember(saved.get(), saved::set);
        assertEquals(21, nextSession.beginRead().after());
    }

    @Test public void aFailedReadDoesNotDiscardUnreadEvents() {
        var inbox = initialized();
        var failed = inbox.beginRead();
        inbox.failed(failed);
        assertEquals(20, inbox.beginRead().after());
    }

    @Test public void onlyOneReceiverCanConsumeUntilPresentationIsConfirmed() {
        var inbox = initialized();
        var read = inbox.beginRead();
        assertNull(inbox.beginRead());
        var page = inbox.received(read, new NotificationBatch(20, 21, List.of(notice(21)), false));
        assertNull(inbox.beginRead());
        assertTrue(inbox.complete(page, true));
        assertEquals(21, inbox.beginRead().after());
    }

    @Test public void aLateCallbackFromAStoppedReceiverCannotConfirmTheReplacementPage() {
        var inbox = initialized();
        var stopped = nextPage(inbox);
        inbox.release();
        var replacement = nextPage(inbox);
        assertFalse(inbox.complete(stopped, true));
        assertNull(inbox.beginRead());
        assertTrue(inbox.complete(replacement, true));
        assertEquals(21, inbox.beginRead().after());
    }

    @Test public void aLateHttpResponseCannotTakeOwnershipFromANewRead() {
        var inbox = initialized();
        var oldRead = inbox.beginRead();
        inbox.release();
        var currentRead = inbox.beginRead();
        assertNull(inbox.received(oldRead, new NotificationBatch(20, 21, List.of(notice(21)), false)));
        inbox.failed(oldRead);
        assertNull(inbox.beginRead());
        var page = inbox.received(currentRead, new NotificationBatch(20, 21, List.of(notice(21)), false));
        assertTrue(inbox.complete(page, true));
        assertEquals(21, inbox.beginRead().after());
    }

    @Test public void switchingAccountsDoesNotTransferConfirmationEvenForIdenticalPages() {
        var firstAccount = initialized();
        var secondAccount = initialized();
        var first = nextPage(firstAccount);
        var second = nextPage(secondAccount);
        assertEquals(first, second);
        assertFalse(secondAccount.complete(first, true));
        assertTrue(secondAccount.complete(second, true));
        assertFalse(firstAccount.complete(first, false));
        assertEquals(20, firstAccount.beginRead().after());
        assertEquals(21, secondAccount.beginRead().after());
    }

    @Test public void aRepeatedConfirmationCannotRegressTheConfirmedSequence() {
        var inbox = initialized();
        var first = nextPage(inbox);
        assertTrue(inbox.complete(first, true));
        var read = inbox.beginRead();
        var second = inbox.received(read, new NotificationBatch(21, 22, List.of(notice(22)), false));
        assertTrue(inbox.complete(second, true));
        assertFalse(inbox.complete(first, true));
        assertEquals(22, inbox.beginRead().after());
    }

    @Test public void malformedPagesCannotAdvanceTheCursor() {
        var inbox = initialized();
        var read = inbox.beginRead();
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationBatch(20, 22, List.of(notice(21)), false));
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationBatch(20, 22, List.of(notice(22), notice(21)), false));
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationBatch(20, 21, List.of(notice(21), notice(21)), false));
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationBatch.Notice(21, -1, "RESPONSE", "LATER", "测试课堂"));
        inbox.failed(read);
        assertEquals(20, inbox.beginRead().after());
    }

    @Test public void aFullPageAndItsContinuationPreserveAllSequences() {
        var inbox = initialized();
        var notices = new ArrayList<NotificationBatch.Notice>();
        for (long sequence = 21; sequence <= 70; sequence++) { notices.add(notice(sequence)); }
        var read = inbox.beginRead();
        var first = inbox.received(read, new NotificationBatch(20, 70, notices, true));
        assertEquals(50, first.items().size());
        assertTrue(first.hasNext());
        assertTrue(inbox.complete(first, true));
        var continuation = inbox.beginRead();
        var last = inbox.received(continuation, new NotificationBatch(70, 71, List.of(notice(71)), false));
        assertEquals(71, last.items().get(0).sequence());
        assertTrue(inbox.complete(last, true));
        notices.add(notice(71));
        assertThrows(IllegalArgumentException.class, () -> new NotificationBatch(20, 71, notices, false));
    }

    @Test public void anUnknownNonemptyCodeRemainsAValidEventWithoutInventingItsMeaning() {
        var unknown = new NotificationBatch.Notice(21, 7, "RESPONSE", "FUTURE_CODE", "测试课堂");
        assertEquals("FUTURE_CODE", new NotificationBatch(20, 21, List.of(unknown), false).items().get(0).code());
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationBatch.Notice(21, 7, "RESPONSE", " ", "测试课堂"));
    }
}
