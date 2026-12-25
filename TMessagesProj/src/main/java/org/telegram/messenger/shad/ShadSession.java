/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.shad;

import java.util.UUID;

/** Account-isolated Shad credentials and display metadata. Never log or expose secret fields. */
public final class ShadSession {
    public final String accountId;
    public final String phoneNumber;
    public final String authToken;
    public final String privateKeyBase64;
    public final String apiUrl;
    public final String deviceHash;
    public final String shadUserGuid;
    public final String displayName;
    public final long createdAtMillis;

    public ShadSession(String phoneNumber, String authToken, String privateKeyBase64,
                       String apiUrl, String deviceHash, String shadUserGuid, String displayName) {
        this(UUID.randomUUID().toString(), phoneNumber, authToken, privateKeyBase64,
                apiUrl, deviceHash, shadUserGuid, displayName, System.currentTimeMillis());
    }

    ShadSession(String accountId, String phoneNumber, String authToken, String privateKeyBase64,
                String apiUrl, String deviceHash, String shadUserGuid, String displayName,
                long createdAtMillis) {
        this.accountId = require(accountId, "accountId");
        this.phoneNumber = require(phoneNumber, "phoneNumber");
        this.authToken = require(authToken, "authToken");
        this.privateKeyBase64 = require(privateKeyBase64, "privateKeyBase64");
        this.apiUrl = require(apiUrl, "apiUrl");
        this.deviceHash = require(deviceHash, "deviceHash");
        this.shadUserGuid = shadUserGuid == null ? "" : shadUserGuid;
        this.displayName = displayName == null ? "" : displayName;
        this.createdAtMillis = createdAtMillis;
    }

    private static String require(String value, String name) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    @Override
    public String toString() {
        return "ShadSession{accountId='" + accountId + "', phoneNumber='" + phoneNumber
                + "', displayName='" + displayName + "', credentials=[REDACTED]}";
    }
}
