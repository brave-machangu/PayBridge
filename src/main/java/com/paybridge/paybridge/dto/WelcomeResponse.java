package com.paybridge.paybridge.dto;

public record WelcomeResponse(
		String application,
		String version,
		String message,
		String currency
) {
}
