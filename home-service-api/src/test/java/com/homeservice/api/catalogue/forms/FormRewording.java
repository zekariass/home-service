package com.homeservice.api.catalogue.forms;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Rewords a form definition the way an editor or translator would: every label, help text, unit
 * label and section title changes, in every language, Amharic is (re)written, and sections and
 * the questions in them are shown in reverse order. Only the presentation layer changes.
 */
public final class FormRewording {

	private FormRewording() {
	}

	public static ObjectNode reword(JsonNode definition) {
		ObjectNode reworded = (ObjectNode) definition.deepCopy();
		JsonNode ui = reworded.get("ui");
		rewordTexts(ui);
		ArrayNode sections = (ArrayNode) ui.get("sections");
		List<JsonNode> reversed = new ArrayList<>();
		sections.forEach(reversed::add);
		Collections.reverse(reversed);
		sections.removeAll();
		for (JsonNode section : reversed) {
			ArrayNode questions = (ArrayNode) section.get("questions");
			List<JsonNode> ids = new ArrayList<>();
			questions.forEach(ids::add);
			Collections.reverse(ids);
			questions.removeAll();
			ids.forEach(questions::add);
			sections.add(section);
		}
		return reworded;
	}

	/** Every Text map: an object whose "en" entry is an object with a "text". */
	private static void rewordTexts(JsonNode node) {
		if (node.isObject()) {
			JsonNode english = node.get("en");
			if (english != null && english.isObject() && english.has("text")) {
				ObjectNode text = (ObjectNode) node;
				String original = english.get("text").asString();
				((ObjectNode) english).put("text", "Reworded: " + original);
				text.putObject("am").put("text", "እንደገና የተጻፈ፦ " + original).put("needsReview", true);
				return;
			}
			node.forEach(FormRewording::rewordTexts);
		}
		else if (node.isArray()) {
			node.forEach(FormRewording::rewordTexts);
		}
	}

}
