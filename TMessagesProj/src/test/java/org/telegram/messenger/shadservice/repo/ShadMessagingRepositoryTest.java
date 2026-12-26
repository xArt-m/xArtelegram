package org.telegram.messenger.shadservice.repo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.model.AppContact;
import org.telegram.messenger.shadservice.model.AppConversation;
import org.telegram.messenger.shadservice.model.AppMessage;
import org.telegram.messenger.shadservice.model.AppMessagePage;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.transport.ShadTransport;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Offline pagination and ownership tests with a scripted transport. */
public class ShadMessagingRepositoryTest {

    private static final String AUTH = "abcdefghijklmnopqrstuvwxyzabcdef";

    private static ShadSession session(String guid) {
        return new ShadSession(guid, null, "ua", "unused",
                AUTH.getBytes(StandardCharsets.ISO_8859_1), "device", true);
    }

    private static JSONObject json(String value) throws Exception {
        return new JSONObject(value);
    }

    private static final class FakeTransport extends ShadTransport {
        private final List<JSONObject> responses;
        private final List<JSONObject> inputs = new ArrayList<>();
        private final List<String> methods = new ArrayList<>();
        private int index;

        FakeTransport(JSONObject... responses) {
            this.responses = Arrays.asList(responses);
        }

        @Override
        public JSONObject request(String method, JSONObject input, ShadSession session)
                throws ShadException {
            methods.add(method);
            inputs.add(input);
            if (index >= responses.size()) {
                throw ShadException.protocol("unexpected scripted request");
            }
            return responses.get(index++);
        }
    }

    @Test
    public void conversationsFollowAndValidateCursors() throws Exception {
        FakeTransport fake = new FakeTransport(
                json("{\"data\":{\"chats\":[{\"object_guid\":\"u0-peer\",\"abs_object\":"
                        + "{\"type\":\"User\",\"first_name\":\"A\"}}],\"has_continue\":true,"
                        + "\"next_start_id\":\"cursor-1\"}}"),
                json("{\"data\":{\"chats\":[{\"object_guid\":\"g0-group\","
                        + "\"group\":{\"group_guid\":\"g0-group\",\"group_title\":\"Group\"}}],"
                        + "\"has_continue\":false}}"));
        List<AppConversation> result = new ShadMessagingRepository(fake)
                .getConversations("u0-owner", session("u0-owner"));
        assertEquals(2, result.size());
        assertEquals("cursor-1", fake.inputs.get(1).getString("start_id"));
        assertEquals("A", result.get(0).displayTitle());
    }

    @Test
    public void mixedAccountArgumentsAreRejectedBeforeRpc() throws Exception {
        FakeTransport fake = new FakeTransport();
        try {
            new ShadMessagingRepository(fake).getConversations("u0-other", session("u0-owner"));
            fail("cross-account session accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_INPUT, expected.kind);
        }
        assertTrue(fake.inputs.isEmpty());
    }

    @Test
    public void userIdentityMismatchIsRejected() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"user\":{\"user_guid\":\"u0-other\"}}}"));
        try {
            new ShadMessagingRepository(fake).getUserInfo("u0-owner", session("u0-owner"), null);
            fail("wrong user identity accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void messageFromAnotherConversationIsRejected() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"messages\":[{\"message_id\":\"2\","
                        + "\"object_guid\":\"g0-other\",\"text\":\"x\"}]}}"));
        try {
            new ShadMessagingRepository(fake).getMessagesPage(
                    "u0-owner", session("u0-owner"), "g0-owner", null, 20);
            fail("cross-chat message accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void nonAdvancingMessageCursorIsRejected() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"messages\":[],\"has_continue\":true,\"new_max_id\":\"10\"}}"));
        try {
            new ShadMessagingRepository(fake).getMessagesPage(
                    "u0-owner", session("u0-owner"), "g0-owner", "10", 20);
            fail("non-advancing cursor accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void malformedPaginationBooleanIsRejected() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"chats\":[],\"has_continue\":\"perhaps\"}}"));
        try {
            new ShadMessagingRepository(fake).getConversations("u0-owner", session("u0-owner"));
            fail("malformed boolean accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void sendRequiresServerMessageIdentity() throws Exception {
        FakeTransport missing = new FakeTransport(json("{\"status\":\"OK\",\"data\":{}}"));
        try {
            new ShadMessagingRepository(missing).sendMessage(
                    "u0-owner", session("u0-owner"), "u0-peer", "hello", null);
            fail("unconfirmed send accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }

        FakeTransport valid = new FakeTransport(json(
                "{\"data\":{\"message_update\":{\"message_id\":\"42\","
                        + "\"message\":{\"message_id\":\"42\",\"object_guid\":\"u0-peer\","
                        + "\"text\":\"hello\"}}}}"));
        new ShadMessagingRepository(valid).sendMessage(
                "u0-owner", session("u0-owner"), "u0-peer", "hello", null);
        assertEquals("u0-peer", valid.inputs.get(0).getString("object_guid"));
    }

    @Test
    public void invalidPageLimitDoesNotCallServer() throws Exception {
        FakeTransport fake = new FakeTransport();
        try {
            new ShadMessagingRepository(fake).getMessagesPage(
                    "u0-owner", session("u0-owner"), "g0-owner", null, 0);
            fail("zero limit accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_INPUT, expected.kind);
        }
        assertTrue(fake.inputs.isEmpty());
    }

    @Test
    public void messagePageAcceptsUpdatedMessagesAndContinuationAlias() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"updated_messages\":[{\"message_id\":\"7\",\"text\":\"x\"}],"
                        + "\"new_has_continue\":true,\"new_max_id\":\"7\"}}"));
        AppMessagePage page = new ShadMessagingRepository(fake).getMessagesPage(
                "u0-owner", session("u0-owner"), "g0-owner", null, 20);
        assertEquals(1, page.messages.size());
        assertEquals("7", page.nextMaxId);
        assertTrue(page.hasContinue);
        assertEquals("g0-owner", page.messages.get(0).chatGuid);
    }

    @Test
    public void conflictingNestedMessageIdentityIsRejected() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"messages\":[{\"message_id\":\"8\",\"object_guid\":\"g0-owner\","
                        + "\"message\":{\"message_id\":\"9\",\"object_guid\":\"g0-owner\"}}]}}"));
        try {
            new ShadMessagingRepository(fake).getMessagesPage(
                    "u0-owner", session("u0-owner"), "g0-owner", null, 20);
            fail("conflicting nested message IDs accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void sendRejectsCrossChatResponse() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"message_update\":{\"message_id\":\"42\","
                        + "\"message\":{\"message_id\":\"42\",\"object_guid\":\"u0-other\"}}}}"));
        try {
            new ShadMessagingRepository(fake).sendMessage(
                    "u0-owner", session("u0-owner"), "u0-peer", "hello", null);
            fail("cross-chat send response accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void conflictingContinuationFieldsAreRejected() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"chats\":[],\"has_continue\":true,\"new_has_continue\":false}}"));
        try {
            new ShadMessagingRepository(fake).getConversations("u0-owner", session("u0-owner"));
            fail("conflicting continuation fields accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.PROTOCOL, expected.kind);
        }
    }

    @Test
    public void deleteLimitIsValidatedBeforeRpc() throws Exception {
        FakeTransport fake = new FakeTransport();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i <= 50; i++) {
            ids.add("id-" + i);
        }
        try {
            new ShadMessagingRepository(fake).deleteMessages(
                    "u0-owner", session("u0-owner"), "g0-owner", ids, true);
            fail("over-limit delete accepted");
        } catch (ShadException expected) {
            assertEquals(ShadException.FailureKind.INVALID_INPUT, expected.kind);
        }
        assertTrue(fake.inputs.isEmpty());
    }

    @Test
    public void conversationRejectsConflictingNestedGuid() throws Exception {
        assertEquals(null, AppConversation.fromJson(json(
                "{\"object_guid\":\"g0-owner\",\"group\":{\"group_guid\":\"g0-other\"}}"),
                "u0-owner"));
    }

    @Test
    public void conversationRejectsExplicitCrossAccountPayload() throws Exception {
        assertEquals(null, AppConversation.fromJson(json(
                "{\"account_id\":\"u0-other\",\"object_guid\":\"g0-owner\"}"), "u0-owner"));
    }

    @Test
    public void messagePageAcceptsSingularUpdatedMessageWrapper() throws Exception {
        FakeTransport fake = new FakeTransport(json(
                "{\"data\":{\"updated_messages\":[{\"updated_message\":{"
                        + "\"message_id\":\"7\",\"object_guid\":\"g0-owner\",\"text\":\"x\"}}]}}"));
        AppMessagePage page = new ShadMessagingRepository(fake).getMessagesPage(
                "u0-owner", session("u0-owner"), "g0-owner", null, 20);
        assertEquals(1, page.messages.size());
        assertEquals("7", page.messages.get(0).messageId);
        assertEquals("x", page.messages.get(0).text);
        assertEquals("g0-owner", page.messages.get(0).chatGuid);
        assertEquals(null, AppMessage.fromJson(json(
                "{\"updated_message\":{\"account_id\":\"u0-other\",\"message_id\":\"7\"}}"),
                "u0-owner"));
    }

    @Test
    public void contactUnwrapsNestedEnvelopeAndChecksNestedAccount() throws Exception {
        AppContact contact = AppContact.fromJson(json(
                "{\"data\":{\"contact\":{\"user\":{\"user_guid\":\"u0-peer\","
                        + "\"first_name\":\"A\"}}}}"), "u0-owner");
        assertEquals("u0-peer", contact.userGuid);
        assertEquals("A", contact.firstName);
        assertEquals(null, AppContact.fromJson(json(
                "{\"data\":{\"account_id\":\"u0-other\",\"contact\":{\"user\":{"
                        + "\"user_guid\":\"u0-peer\"}}}}"), "u0-owner"));
    }

    @Test
    public void conversationUnwrapsDataEnvelopeAndChecksNestedAccount() throws Exception {
        AppConversation conversation = AppConversation.fromJson(json(
                "{\"data\":{\"object_guid\":\"g0-owner\",\"abs_object\":"
                        + "{\"type\":\"Group\",\"title\":\"Group\"}}}"), "u0-owner");
        assertEquals("g0-owner", conversation.objectGuid);
        assertEquals("Group", conversation.displayTitle());
        assertEquals(null, AppConversation.fromJson(json(
                "{\"data\":{\"account_id\":\"u0-other\",\"object_guid\":\"g0-owner\"}}"),
                "u0-owner"));
    }

    @Test
    public void pageRejectsMissingMessageIdentity() {
        AppMessage message = new AppMessage();
        message.accountId = "u0-owner";
        message.chatGuid = "g0-owner";
        List<AppMessage> messages = new ArrayList<>();
        messages.add(message);
        try {
            new AppMessagePage("u0-owner", "g0-owner", messages, null, false);
            fail("page with missing message ID accepted");
        } catch (IllegalArgumentException expected) {
            // Expected: a page must contain real, unique message identities.
        }
    }
}
