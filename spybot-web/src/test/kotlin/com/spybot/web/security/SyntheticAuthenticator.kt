package com.spybot.web.security

import com.webauthn4j.converter.AttestationObjectConverter
import com.webauthn4j.converter.util.ObjectConverter
import com.webauthn4j.data.attestation.AttestationObject
import com.webauthn4j.data.attestation.authenticator.AAGUID
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData
import com.webauthn4j.data.attestation.authenticator.AuthenticatorData
import com.webauthn4j.data.attestation.authenticator.EC2COSEKey
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement
import com.webauthn4j.data.extension.authenticator.RegistrationExtensionAuthenticatorOutput
import org.springframework.security.web.webauthn.api.AuthenticatorAssertionResponse
import org.springframework.security.web.webauthn.api.Bytes
import org.springframework.security.web.webauthn.api.ImmutableAuthenticationExtensionsClientOutputs
import org.springframework.security.web.webauthn.api.ImmutableCredentialRecord
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCose
import org.springframework.security.web.webauthn.api.PublicKeyCredential
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRequestOptions
import org.springframework.security.web.webauthn.api.PublicKeyCredentialType
import org.springframework.security.web.webauthn.management.RelyingPartyAuthenticationRequest
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant

/** An EC P-256 software authenticator: enough to register a record and sign assertions. */
internal class SyntheticAuthenticator(
    private val rpId: String,
    private val origin: String,
) {
    private val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val credentialId: Bytes = Bytes.random()

    // Like a real authenticator, count every assertion it signs: the relying party rejects a
    // counter that does not go up as a cloned authenticator.
    private var lastSignCount = 0L

    fun credentialRecord(userHandle: Bytes): ImmutableCredentialRecord {
        val cose = EC2COSEKey.create(keyPair.public as ECPublicKey, COSEAlgorithmIdentifier.ES256)
        val objectConverter = ObjectConverter()
        val coseBytes = objectConverter.cborConverter.writeValueAsBytes(cose)
        // Spring reads the public key back out of the attestation object on login, so the
        // record needs a real (if unattested) one: authenticator data with the credential.
        val attestedData = AttestedCredentialData(AAGUID.ZERO, credentialId.bytes, cose)
        val authenticatorData =
            AuthenticatorData<RegistrationExtensionAuthenticatorOutput>(
                MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray()),
                (
                    AuthenticatorData.BIT_UP.toInt() or AuthenticatorData.BIT_UV.toInt() or AuthenticatorData.BIT_BE.toInt() or
                        AuthenticatorData.BIT_BS.toInt() or
                        AuthenticatorData.BIT_AT.toInt()
                ).toByte(),
                0,
                attestedData,
            )
        val attestationObject =
            AttestationObjectConverter(
                objectConverter,
            ).convertToBytes(AttestationObject(authenticatorData, NoneAttestationStatement()))
        val registrationClientData =
            """{"type":"webauthn.create","challenge":"${Bytes.random().toBase64UrlString()}","origin":"$origin","crossOrigin":false}"""
                .toByteArray()
        return ImmutableCredentialRecord
            .builder()
            .credentialType(PublicKeyCredentialType.PUBLIC_KEY)
            .credentialId(credentialId)
            .userEntityUserId(userHandle)
            .publicKey(ImmutablePublicKeyCose(coseBytes))
            .signatureCount(0)
            .uvInitialized(true)
            .transports(emptySet())
            .backupEligible(true)
            .backupState(true)
            .attestationObject(Bytes(attestationObject))
            .attestationClientDataJSON(Bytes(registrationClientData))
            .label("Synthetic authenticator")
            .created(Instant.now())
            .build()
    }

    fun assertionJson(
        userHandle: Bytes,
        challenge: String,
    ): String {
        val request =
            assertion(
                userHandle,
                challenge =
                    Bytes(
                        java.util.Base64
                            .getUrlDecoder()
                            .decode(challenge),
                    ),
            )
        val credential = request.publicKey
        val response = credential.response
        val id = credentialId.toBase64UrlString()
        return """{"id":"$id","rawId":"$id","type":"public-key","clientExtensionResults":{},""" +
            """"response":{"clientDataJSON":"${response.clientDataJSON.toBase64UrlString()}",""" +
            """"authenticatorData":"${response.authenticatorData.toBase64UrlString()}",""" +
            """"signature":"${response.signature.toBase64UrlString()}",""" +
            """"userHandle":"${userHandle.toBase64UrlString()}"}}"""
    }

    fun assertion(
        userHandle: Bytes,
        signCount: Long = ++lastSignCount,
        challenge: Bytes = Bytes.random(),
    ): RelyingPartyAuthenticationRequest {
        val requestOptions =
            PublicKeyCredentialRequestOptions
                .builder()
                .challenge(challenge)
                .rpId(rpId)
                .build()
        val clientDataJson =
            """{"type":"webauthn.get","challenge":"${challenge.toBase64UrlString()}","origin":"$origin","crossOrigin":false}"""
                .toByteArray()
        val sha256 = MessageDigest.getInstance("SHA-256")
        val authenticatorData =
            sha256.digest(rpId.toByteArray()) +
                byteArrayOf(0x1d) + // UP | UV | BE | BS
                byteArrayOf((signCount shr 24).toByte(), (signCount shr 16).toByte(), (signCount shr 8).toByte(), signCount.toByte())
        val signature =
            Signature
                .getInstance("SHA256withECDSA")
                .apply {
                    initSign(keyPair.private as ECPrivateKey)
                    update(authenticatorData + sha256.digest(clientDataJson))
                }.sign()
        val response =
            AuthenticatorAssertionResponse
                .builder()
                .clientDataJSON(Bytes(clientDataJson))
                .authenticatorData(Bytes(authenticatorData))
                .signature(Bytes(signature))
                .userHandle(userHandle)
                .build()

        @Suppress("UNCHECKED_CAST")
        val credential =
            PublicKeyCredential
                .builder<AuthenticatorAssertionResponse>()
                .id(credentialId.toBase64UrlString())
                .rawId(credentialId)
                .type(PublicKeyCredentialType.PUBLIC_KEY)
                .response(response)
                .clientExtensionResults(ImmutableAuthenticationExtensionsClientOutputs(emptyList()))
                .build() as PublicKeyCredential<AuthenticatorAssertionResponse>
        return RelyingPartyAuthenticationRequest(requestOptions, credential)
    }
}
