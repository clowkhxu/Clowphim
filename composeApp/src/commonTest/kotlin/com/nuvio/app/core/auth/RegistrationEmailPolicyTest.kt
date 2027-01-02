package com.nuvio.app.core.auth

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RegistrationEmailPolicyTest {
    @Test
    fun `accepts common email providers case insensitively`() {
        assertTrue(isAllowedRegistrationEmail("Person+tag@Gmail.com"))
        assertTrue(isAllowedRegistrationEmail("person@outlook.com"))
        assertTrue(isAllowedRegistrationEmail("person@yahoo.com"))
        assertTrue(isAllowedRegistrationEmail("person@icloud.com"))
    }

    @Test
    fun `rejects custom and malformed email domains`() {
        assertFalse(isAllowedRegistrationEmail("person@example.org"))
        assertFalse(isAllowedRegistrationEmail("person@gmail.com.example.org"))
        assertFalse(isAllowedRegistrationEmail("person@gmail.com@outlook.com"))
        assertFalse(isAllowedRegistrationEmail("@gmail.com"))
    }
}
