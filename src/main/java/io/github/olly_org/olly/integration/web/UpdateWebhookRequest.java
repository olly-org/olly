package io.github.olly_org.olly.integration.web;

import java.util.List;

record UpdateWebhookRequest(
    String url, String description, List<String> eventTypes, Boolean enabled) {}
