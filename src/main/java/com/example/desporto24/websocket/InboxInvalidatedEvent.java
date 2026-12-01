package com.example.desporto24.websocket;

import java.util.Set;

/** Tell these accounts to reload their inbox (message requests, accepted chats, friendships). */
public record InboxInvalidatedEvent(Set<String> usernames) {}
