package com.example.androidprojetfac;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

/** Unit tests for the LLM response parser in {@link AssistantCore}. */
public class AssistantCoreParseTest {

    /** Wraps assistant content in a chat-completions response body. */
    private static String response(String content) throws JSONException {
        JSONObject message = new JSONObject().put("role", "assistant").put("content", content);
        JSONObject choice = new JSONObject().put("index", 0).put("message", message);
        return new JSONObject().put("choices", new JSONArray().put(choice)).toString();
    }

    private static AssistantCore.AssistantResult parse(String content) throws Exception {
        return AssistantCore.parseResponse(response(content));
    }

    private static void assertAction(AssistantCore.AssistantAction a, String action, String value) {
        assertEquals(action, a.action);
        assertEquals(value, a.value);
    }

    // --- {"actions":[...],"message":"..."} ---

    @Test
    public void actionsObject_multipleActionsInOrder() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"actions\":[{\"action\":\"timer\",\"value\":\"300\"},"
                        + "{\"action\":\"spotify_search\",\"value\":\"jazz\"},"
                        + "{\"action\":\"camera\",\"value\":\"\"}],"
                        + "\"message\":\"Timer started, and some jazz for you.\"}");
        assertEquals(3, r.actions.size());
        assertAction(r.actions.get(0), "timer", "300");
        assertAction(r.actions.get(1), "spotify_search", "jazz");
        assertAction(r.actions.get(2), "camera", "");
        assertEquals("Timer started, and some jazz for you.", r.message);
    }

    @Test
    public void actionsObject_emptyActionsIsPlainReply() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"actions\":[],\"message\":\"I'm afraid I didn't quite understand.\"}");
        assertTrue(r.actions.isEmpty());
        assertEquals("I'm afraid I didn't quite understand.", r.message);
    }

    @Test
    public void actionsObject_skipsNoneUnknownAndBlankKeepingOrder() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"actions\":[{\"action\":\"none\",\"value\":\"x\"},"
                        + "{\"action\":\"alarm\",\"value\":\"07:30\"},"
                        + "{\"action\":\"UNKNOWN\",\"value\":\"y\"},"
                        + "{\"action\":\"  \",\"value\":\"z\"},"
                        + "{\"value\":\"no action key\"},"
                        + "{\"action\":\"None\"},"
                        + "{\"action\":\" map \",\"value\":\"Paris\"}],"
                        + "\"message\":\"Done.\"}");
        assertEquals(2, r.actions.size());
        assertAction(r.actions.get(0), "alarm", "07:30");
        assertAction(r.actions.get(1), "map", "Paris");   // action name is trimmed
        assertEquals("Done.", r.message);
    }

    @Test
    public void actionsObject_missingValueAndNumericValue() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"actions\":[{\"action\":\"camera\"},{\"action\":\"timer\",\"value\":300}],"
                        + "\"message\":\"Opening camera.\"}");
        assertAction(r.actions.get(0), "camera", "");
        assertAction(r.actions.get(1), "timer", "300");
    }

    @Test
    public void actionsObject_missingMessageGivesEmptyMessage() throws Exception {
        AssistantCore.AssistantResult r = parse("{\"actions\":[{\"action\":\"camera\",\"value\":\"\"}]}");
        assertEquals(1, r.actions.size());
        assertEquals("", r.message);
    }

    @Test
    public void actionsObject_messageIsTrimmed() throws Exception {
        AssistantCore.AssistantResult r = parse("{\"actions\":[],\"message\":\"  Certainly.  \"}");
        assertEquals("Certainly.", r.message);
    }

    // --- plain array ---

    @Test
    public void array_actionsInOrderAndMessagesJoined() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "[{\"action\":\"timer\",\"value\":\"60\",\"message\":\"Starting the timer.\"},"
                        + "{\"action\":\"none\",\"value\":\"\",\"message\":\"\"},"
                        + "{\"action\":\"youtube\",\"value\":\"lofi\",\"message\":\" Opening YouTube. \"}]");
        assertEquals(2, r.actions.size());
        assertAction(r.actions.get(0), "timer", "60");
        assertAction(r.actions.get(1), "youtube", "lofi");
        assertEquals("Starting the timer. Opening YouTube.", r.message);
    }

    @Test
    public void array_empty() throws Exception {
        AssistantCore.AssistantResult r = parse("[]");
        assertTrue(r.actions.isEmpty());
        assertEquals("", r.message);
    }

    @Test
    public void array_onlyNoneKeepsMessage() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "[{\"action\":\"none\",\"value\":\"\",\"message\":\"Paris is the capital of France.\"}]");
        assertTrue(r.actions.isEmpty());
        assertEquals("Paris is the capital of France.", r.message);
    }

    // --- legacy single object ---

    @Test
    public void legacySingleObject_action() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"action\":\"call\",\"value\":\"0612345678\",\"message\":\"Placing the call.\"}");
        assertEquals(1, r.actions.size());
        assertAction(r.actions.get(0), "call", "0612345678");
        assertEquals("Placing the call.", r.message);
    }

    @Test
    public void legacySingleObject_noneIsPlainReply() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"action\":\"none\",\"value\":\"\",\"message\":\"Good evening.\"}");
        assertTrue(r.actions.isEmpty());
        assertEquals("Good evening.", r.message);
    }

    @Test
    public void legacySingleObject_unknownIsPlainReply() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "{\"action\":\"unknown\",\"value\":\"\",\"message\":\"I'm afraid I didn't quite understand.\"}");
        assertTrue(r.actions.isEmpty());
        assertEquals("I'm afraid I didn't quite understand.", r.message);
    }

    @Test
    public void actionsNotAnArray_fallsBackToSingleObject() throws Exception {
        AssistantCore.AssistantResult r = parse("{\"actions\":\"timer\",\"message\":\"Hm.\"}");
        assertTrue(r.actions.isEmpty());
        assertEquals("Hm.", r.message);
    }

    // --- markdown fences ---

    @Test
    public void markdownFencesAreStripped() throws Exception {
        AssistantCore.AssistantResult r = parse(
                "```json\n{\"actions\":[{\"action\":\"web\",\"value\":\"example.com\"}],"
                        + "\"message\":\"Opening the website.\"}\n```");
        assertEquals(1, r.actions.size());
        assertAction(r.actions.get(0), "web", "example.com");
        assertEquals("Opening the website.", r.message);

        r = parse("```\n[{\"action\":\"camera\",\"value\":\"\",\"message\":\"Opening camera.\"}]\n```");
        assertAction(r.actions.get(0), "camera", "");
    }

    // --- result is read-only ---

    @Test
    public void actionsListIsUnmodifiable() throws Exception {
        List<AssistantCore.AssistantAction> actions = parse("{\"actions\":[],\"message\":\"\"}").actions;
        assertThrows(UnsupportedOperationException.class,
                () -> actions.add(new AssistantCore.AssistantAction("call", "1")));
    }

    // --- malformed input ---

    @Test
    public void malformedContentThrows() {
        assertThrows(JSONException.class, () -> parse("Sure! I'll set a timer."));
        assertThrows(JSONException.class, () -> parse("{\"actions\":[{\"action\":\"timer\""));
        assertThrows(JSONException.class, () -> parse("[{\"action\":\"timer\",\"value\":\"1\"}"));
        assertThrows(JSONException.class, () -> parse(""));
    }

    @Test
    public void nonObjectArrayItemThrows() {
        assertThrows(JSONException.class, () -> parse("[\"timer\"]"));
        assertThrows(JSONException.class, () -> parse("{\"actions\":[\"timer\"],\"message\":\"x\"}"));
    }

    @Test
    public void malformedEnvelopeThrows() {
        assertThrows(JSONException.class, () -> AssistantCore.parseResponse("not json"));
        assertThrows(JSONException.class, () -> AssistantCore.parseResponse("{}"));
        assertThrows(JSONException.class, () -> AssistantCore.parseResponse("{\"choices\":[]}"));
        assertThrows(JSONException.class,
                () -> AssistantCore.parseResponse("{\"error\":{\"message\":\"Invalid API key\"}}"));
    }
}
