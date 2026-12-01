package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class AdministratorContactTest {
    @Test public void missingAddressDoesNotInventAContactChannel() {
        var contact = new AdministratorContact(null);
        assertFalse(contact.available());
        assertThrows(IllegalStateException.class, () -> contact.draftUri("juice"));
    }

    @Test public void untrustedAddressCannotAddRecipientsOrMailHeaders() {
        for (String email : new String[]{"help@example.org?bcc=other@example.org", "a@b.org\r\nBcc:x@y.org",
                "a%0ABcc@example.org", "a b@example.org", "not-an-email"}) {
            assertThrows(IllegalArgumentException.class, () -> new AdministratorContact(email));
        }
    }

    @Test public void usernameIsDraftTextAndCannotInjectRecipientParameters() {
        var contact = new AdministratorContact(" help@example.org ");
        assertTrue(contact.available());
        assertEquals("help@example.org", contact.email());
        String draft = contact.draftUri("juice&bcc=another@example.org\n体验");
        URI.create(draft);
        assertEquals(1, draft.chars().filter(c -> c == '&').count());
        assertTrue(URLDecoder.decode(draft, StandardCharsets.UTF_8).contains("用户名：juice&bcc=another@example.org\n体验"));
    }
}
