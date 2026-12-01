package edu.ustc.classroom.android;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class NotificationSessionTest {
    @Test public void lateDestructionAfterRestartCannotClearTheSameAccount() {
        var sessions = new NotificationSession<Object>();
        var account = new Object();
        var oldService = sessions.start(account);
        assertSame(oldService, sessions.stop());
        var replacement = sessions.start(account);
        assertSame(oldService.client(), replacement.client());
        assertTrue(replacement.generation() > oldService.generation());
        assertFalse(sessions.retire(oldService));
        assertSame(replacement, sessions.current());
        assertTrue(sessions.isCurrent(replacement));
    }

    @Test public void aRetiredAccountCannotDeactivateTheNewAccount() {
        var sessions = new NotificationSession<Object>();
        var first = sessions.start(new Object());
        var second = sessions.start(new Object());
        assertFalse(sessions.retire(first));
        assertTrue(sessions.isCurrent(second));
        assertSame(second.client(), sessions.current().client());
    }

    @Test public void anOldReceiverCannotAcknowledgeOrReleaseTheNewInFlightPage() {
        var sessions = new NotificationSession<NotificationCursor>();
        var account = new NotificationCursor();
        var oldService = sessions.start(account);
        var read = account.beginRead();
        var oldPage = account.received(read, new NotificationBatch(-1, 20, List.of(), false));
        sessions.stop().client().release();
        var replacement = sessions.start(account);
        var newRead = account.beginRead();
        var newPage = account.received(newRead, new NotificationBatch(-1, 25, List.of(), false));
        if (sessions.retire(oldService)) { oldService.client().release(); }
        assertFalse(account.complete(oldPage, sessions.isCurrent(oldService)));
        assertNull(account.beginRead());
        assertTrue(account.complete(newPage, sessions.isCurrent(replacement)));
        assertEquals(25, account.beginRead().after());
    }

    @Test public void destroyingTheCurrentOwnerStopsOnlyItsGeneration() {
        var sessions = new NotificationSession<Object>();
        var current = sessions.start(new Object());
        assertTrue(sessions.retire(current));
        assertNull(sessions.current());
        assertFalse(sessions.isCurrent(current));
        assertFalse(sessions.retire(current));
    }

    @Test public void anAlreadySentStopActionCannotStopANewerSession() {
        var sessions = new NotificationSession<Object>();
        var account = new Object();
        var first = sessions.start(account);
        sessions.stop();
        var replacement = sessions.start(account);
        assertFalse(sessions.acceptsCommand(first.generation()));
        assertFalse(sessions.acceptsCommand(-1));
        assertTrue(sessions.acceptsCommand(replacement.generation()));
        assertSame(replacement, sessions.current());
        sessions.stop();
        assertFalse(sessions.acceptsCommand(replacement.generation()));
    }
}
