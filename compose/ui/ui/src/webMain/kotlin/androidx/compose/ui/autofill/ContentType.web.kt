/*
 * Copyright 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package androidx.compose.ui.autofill

import kotlin.jvm.JvmInline

actual sealed interface ContentType {
    actual companion object {
        actual val Username: ContentType = PlatformContentType(1L shl 0)
        actual val Password: ContentType = PlatformContentType(1L shl 1)
        actual val EmailAddress: ContentType = PlatformContentType(1L shl 2)
        actual val NewUsername: ContentType = PlatformContentType(1L shl 3)
        actual val NewPassword: ContentType = PlatformContentType(1L shl 4)
        actual val PostalAddress: ContentType = PlatformContentType(1L shl 5)
        actual val PostalCode: ContentType = PlatformContentType(1L shl 6)
        actual val CreditCardNumber: ContentType = PlatformContentType(1L shl 7)
        actual val CreditCardSecurityCode: ContentType = PlatformContentType(1L shl 8)
        actual val CreditCardExpirationDate: ContentType = PlatformContentType(1L shl 9)
        actual val CreditCardExpirationMonth: ContentType = PlatformContentType(1L shl 10)
        actual val CreditCardExpirationYear: ContentType = PlatformContentType(1L shl 11)
        actual val CreditCardExpirationDay: ContentType = PlatformContentType(1L shl 12)
        actual val AddressCountry: ContentType = PlatformContentType(1L shl 13)
        actual val AddressRegion: ContentType = PlatformContentType(1L shl 14)
        actual val AddressLocality: ContentType = PlatformContentType(1L shl 15)
        actual val AddressStreet: ContentType = PlatformContentType(1L shl 16)
        actual val AddressAuxiliaryDetails: ContentType = PlatformContentType(1L shl 17)
        actual val PostalCodeExtended: ContentType = PlatformContentType(1L shl 18)
        actual val PersonFullName: ContentType = PlatformContentType(1L shl 19)
        actual val PersonFirstName: ContentType = PlatformContentType(1L shl 20)
        actual val PersonLastName: ContentType = PlatformContentType(1L shl 21)
        actual val PersonMiddleName: ContentType = PlatformContentType(1L shl 22)
        actual val PersonMiddleInitial: ContentType = PlatformContentType(1L shl 23)
        actual val PersonNamePrefix: ContentType = PlatformContentType(1L shl 24)
        actual val PersonNameSuffix: ContentType = PlatformContentType(1L shl 25)
        actual val PhoneNumber: ContentType = PlatformContentType(1L shl 26)
        actual val PhoneNumberDevice: ContentType = PlatformContentType(1L shl 27)
        actual val PhoneCountryCode: ContentType = PlatformContentType(1L shl 28)
        actual val PhoneNumberNational: ContentType = PlatformContentType(1L shl 29)
        actual val Gender: ContentType = PlatformContentType(1L shl 30)
        actual val BirthDateFull: ContentType = PlatformContentType(1L shl 31)
        actual val BirthDateDay: ContentType = PlatformContentType(1L shl 32)
        actual val BirthDateMonth: ContentType = PlatformContentType(1L shl 33)
        actual val BirthDateYear: ContentType = PlatformContentType(1L shl 34)
        actual val SmsOtpCode: ContentType = PlatformContentType(1L shl 35)
    }

    actual operator fun plus(other: ContentType): ContentType
}

private value class PlatformContentType(val type: Long) : ContentType {
    override fun plus(other: ContentType): ContentType {
        other as PlatformContentType
        return PlatformContentType(type or other.type)
    }
}

private val CONTENT_TYPE_TO_AUTOCOMPLETE = arrayOf(
    (1L shl 4) to "new-password",
    (1L shl 1) to "current-password",
    (1L shl 3) to "username",
    (1L shl 0) to "username",
    (1L shl 35) to "one-time-code",
    (1L shl 2) to "email",
    (1L shl 19) to "name",
    (1L shl 20) to "given-name",
    (1L shl 21) to "family-name",
    (1L shl 22) to "additional-name",
    (1L shl 23) to "additional-name",
    (1L shl 24) to "honorific-prefix",
    (1L shl 25) to "honorific-suffix",
    (1L shl 26) to "tel",
    (1L shl 27) to "tel",
    (1L shl 28) to "tel-country-code",
    (1L shl 29) to "tel-national",
    (1L shl 5) to "street-address",
    (1L shl 16) to "street-address",
    (1L shl 17) to "address-line2",
    (1L shl 15) to "address-level2",
    (1L shl 14) to "address-level1",
    (1L shl 13) to "country-name",
    (1L shl 6) to "postal-code",
    (1L shl 18) to "postal-code",
    (1L shl 7) to "cc-number",
    (1L shl 8) to "cc-csc",
    (1L shl 9) to "cc-exp",
    (1L shl 10) to "cc-exp-month",
    (1L shl 11) to "cc-exp-year",
    (1L shl 31) to "bday",
    (1L shl 32) to "bday-day",
    (1L shl 33) to "bday-month",
    (1L shl 34) to "bday-year",
    (1L shl 30) to "sex",
)

internal fun ContentType.toHtmlAutocompleteToken(): String? {
    val mask = (this as? PlatformContentType)?.type ?: return null
    for (entry in CONTENT_TYPE_TO_AUTOCOMPLETE) {
        if ((mask and entry.first) != 0L) {
            return entry.second
        }
    }
    return null
}
