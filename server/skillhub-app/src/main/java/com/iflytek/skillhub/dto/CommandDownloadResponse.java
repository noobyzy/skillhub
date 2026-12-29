package com.iflytek.skillhub.dto;

public record CommandDownloadResponse(String sha256, String ticket, int lifetimeSeconds, String pinnedPublicKey) {}
