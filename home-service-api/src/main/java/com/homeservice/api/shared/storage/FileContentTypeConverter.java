package com.homeservice.api.shared.storage;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores a {@link FileContentType} as its media type, for example {@code image/jpeg}. */
@Converter
class FileContentTypeConverter implements AttributeConverter<FileContentType, String> {

	@Override
	public String convertToDatabaseColumn(FileContentType attribute) {
		return attribute.mediaType();
	}

	@Override
	public FileContentType convertToEntityAttribute(String dbData) {
		return FileContentType.fromMediaType(dbData)
			.orElseThrow(() -> new IllegalStateException("Unknown content type in stored_file: " + dbData));
	}

}
