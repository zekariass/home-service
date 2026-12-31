package com.homeservice.api.training;

import com.fasterxml.jackson.annotation.JsonValue;

/** The media type of a content file (training.yaml TrainingContentType), with its kind. */
public enum TrainingContentType {

	VIDEO_MP4("video/mp4", TrainingMediaKind.VIDEO),

	IMAGE_JPEG("image/jpeg", TrainingMediaKind.IMAGE),

	IMAGE_PNG("image/png", TrainingMediaKind.IMAGE),

	IMAGE_WEBP("image/webp", TrainingMediaKind.IMAGE),

	AUDIO_MP4("audio/mp4", TrainingMediaKind.AUDIO),

	AUDIO_MPEG("audio/mpeg", TrainingMediaKind.AUDIO);

	private final String mediaType;

	private final TrainingMediaKind kind;

	TrainingContentType(String mediaType, TrainingMediaKind kind) {
		this.mediaType = mediaType;
		this.kind = kind;
	}

	@JsonValue
	public String mediaType() {
		return this.mediaType;
	}

	public TrainingMediaKind kind() {
		return this.kind;
	}

}
