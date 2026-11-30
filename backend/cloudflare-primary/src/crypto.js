const encoder = new TextEncoder();
const SHA1_DIGEST_INFO = Uint8Array.from([
  0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
  0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
]);

export function base64Url(bytes) {
  let binary = "";
  for (const byte of new Uint8Array(bytes)) binary += String.fromCharCode(byte);
  return btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

export function fromBase64(value) {
  const normalized = value.replaceAll("-", "+").replaceAll("_", "/");
  const binary = atob(normalized.padEnd(Math.ceil(normalized.length / 4) * 4, "="));
  return Uint8Array.from(binary, character => character.charCodeAt(0));
}

// Fixed bound: one isolate only needs the service's handful of configured secrets.
// Entries never leave memory; changed secrets get distinct keys on rotation.
const hmacKeys = new Map();
export async function hmac(secret, value) {
  if (typeof secret !== 'string' || !secret.length) throw new Error('Missing HMAC configuration');
  let pending = hmacKeys.get(secret);
  if (!pending) {
    if (hmacKeys.size >= 8) hmacKeys.delete(hmacKeys.keys().next().value);
    pending = crypto.subtle.importKey("raw", encoder.encode(secret),
      { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
    hmacKeys.set(secret, pending);
    pending.catch(() => { if (hmacKeys.get(secret) === pending) hmacKeys.delete(secret); });
  }
  const key = await pending;
  return base64Url(await crypto.subtle.sign("HMAC", key, encoder.encode(value)));
}

export async function issueToken(env, subject) {
  const payload = base64Url(encoder.encode(JSON.stringify({
    v: 1,
    sub: subject,
    exp: Date.now() + 15 * 60_000,
    nonce: base64Url(crypto.getRandomValues(new Uint8Array(12)))
  })));
  return `${payload}.${await hmac(env.AUTH_TOKEN_SECRET, payload)}`;
}

export async function verifyToken(env, authorization) {
  if (typeof authorization !== "string" || authorization.length > 4096 || !authorization.startsWith("Bearer ")) return null;
  const token = authorization.slice(7);
  const separator = token.lastIndexOf(".");
  if (separator <= 0) return null;
  const payload = token.slice(0, separator);
  const signature = token.slice(separator + 1);
  const expected = await hmac(env.AUTH_TOKEN_SECRET, payload);
  if (!constantTime(expected, signature)) return null;
  try {
    const value = JSON.parse(new TextDecoder().decode(fromBase64(payload)));
    return value?.v === 1 && typeof value.sub === "string" && value.sub.length >= 32
      && Number.isFinite(value.exp) && value.exp > Date.now() ? value : null;
  } catch {
    return null;
  }
}

export function constantTime(left, right) {
  if (typeof left !== "string" || typeof right !== "string" || left.length !== right.length) return false;
  let different = 0;
  for (let index = 0; index < left.length; index++) {
    different |= left.charCodeAt(index) ^ right.charCodeAt(index);
  }
  return different === 0;
}

export function authProofPayload(challengeId, challenge) {
  return encoder.encode(`SafariUtils-Auth-v1\n${challengeId}\n${challenge}`);
}

export function certificatePayload(uuid, expiresAt, publicKey) {
  const uuidBytes = fromBase64(hexToBase64(uuid));
  const keyBytes = fromBase64(publicKey);
  const result = new Uint8Array(24 + keyBytes.length);
  result.set(uuidBytes, 0);
  const view = new DataView(result.buffer);
  view.setBigInt64(16, BigInt(expiresAt), false);
  result.set(keyBytes, 24);
  return result;
}

function hexToBase64(value) {
  let binary = "";
  for (let index = 0; index < value.length; index += 2) {
    binary += String.fromCharCode(Number.parseInt(value.slice(index, index + 2), 16));
  }
  return btoa(binary);
}

export function derFromServiceKey(value) {
  const stripped = value.replace(/-----BEGIN PUBLIC KEY-----|-----END PUBLIC KEY-----|\s/g, "");
  return fromBase64(stripped);
}

export async function verifyRsaSha256(encodedKey, signature, payload) {
  const key = await crypto.subtle.importKey("spki", encodedKey,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]);
  return crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, signature, payload);
}

/** Verifies Mojang's required legacy SHA-1 certificate using supported primitives. */
export async function verifyMinecraftCertificate(encodedKey, signature, payload) {
  const parsed = parseRsaSubjectPublicKeyInfo(encodedKey);
  if (parsed === null) return false;
  const modulusBytes = parsed.modulus;
  const modulus = unsignedInteger(modulusBytes);
  const exponent = unsignedInteger(parsed.exponent);
  const signed = unsignedInteger(signature);
  if (modulus <= 0n || exponent <= 0n || signed >= modulus) return false;
  const encoded = fixedInteger(modPow(signed, exponent, modulus), modulusBytes.length);
  if (encoded === null) return false;
  const digest = sha1(payload);
  const contentLength = SHA1_DIGEST_INFO.length + digest.length;
  const paddingLength = encoded.length - contentLength - 3;
  if (paddingLength < 8 || encoded[0] !== 0 || encoded[1] !== 1) return false;
  for (let index = 2; index < 2 + paddingLength; index++) {
    if (encoded[index] !== 0xff) return false;
  }
  if (encoded[2 + paddingLength] !== 0) return false;
  let different = 0;
  const contentAt = 3 + paddingLength;
  for (let index = 0; index < SHA1_DIGEST_INFO.length; index++) {
    different |= encoded[contentAt + index] ^ SHA1_DIGEST_INFO[index];
  }
  for (let index = 0; index < digest.length; index++) {
    different |= encoded[contentAt + SHA1_DIGEST_INFO.length + index] ^ digest[index];
  }
  return different === 0;
}

export function validRsaSubjectPublicKeyInfo(encodedKey) {
  return parseRsaSubjectPublicKeyInfo(encodedKey) !== null;
}

function parseRsaSubjectPublicKeyInfo(value) {
  try {
    const outer = derElement(new Uint8Array(value), 0, 0x30);
    if (outer.next !== value.length) return null;
    const algorithm = derElement(outer.content, 0, 0x30);
    const bitString = derElement(outer.content, algorithm.next, 0x03);
    if (bitString.next !== outer.content.length || bitString.content.length < 2
      || bitString.content[0] !== 0) return null;
    const rsa = derElement(bitString.content.subarray(1), 0, 0x30);
    if (rsa.next !== bitString.content.length - 1) return null;
    const modulus = derElement(rsa.content, 0, 0x02);
    const exponent = derElement(rsa.content, modulus.next, 0x02);
    if (exponent.next !== rsa.content.length) return null;
    const normalizedModulus = unsignedDerInteger(modulus.content);
    const normalizedExponent = unsignedDerInteger(exponent.content);
    return normalizedModulus === null || normalizedExponent === null ? null : {
      modulus: normalizedModulus,
      exponent: normalizedExponent
    };
  } catch {
    return null;
  }
}

function derElement(bytes, offset, expectedTag) {
  if (offset + 2 > bytes.length || bytes[offset] !== expectedTag) throw new Error("Invalid DER");
  const firstLength = bytes[offset + 1];
  let length;
  let contentAt;
  if ((firstLength & 0x80) === 0) {
    length = firstLength;
    contentAt = offset + 2;
  } else {
    const count = firstLength & 0x7f;
    if (count === 0 || count > 4 || offset + 2 + count > bytes.length) throw new Error("Invalid DER");
    length = 0;
    for (let index = 0; index < count; index++) length = length * 256 + bytes[offset + 2 + index];
    contentAt = offset + 2 + count;
  }
  const next = contentAt + length;
  if (next > bytes.length) throw new Error("Invalid DER");
  return { content: bytes.subarray(contentAt, next), next };
}

function unsignedDerInteger(bytes) {
  if (bytes.length === 0 || (bytes[0] & 0x80) !== 0) return null;
  const first = bytes[0] === 0 ? 1 : 0;
  if (first === 1 && (bytes.length === 1 || (bytes[1] & 0x80) === 0)) return null;
  return bytes.subarray(first);
}

/** SHA-1 is required by Mojang's legacy service certificate format. */
export function sha1(value) {
  const bytes = new Uint8Array(value);
  const bitLength = BigInt(bytes.length) * 8n;
  const paddedLength = Math.ceil((bytes.length + 9) / 64) * 64;
  const padded = new Uint8Array(paddedLength);
  padded.set(bytes);
  padded[bytes.length] = 0x80;
  const view = new DataView(padded.buffer);
  view.setBigUint64(paddedLength - 8, bitLength, false);

  let h0 = 0x67452301;
  let h1 = 0xefcdab89;
  let h2 = 0x98badcfe;
  let h3 = 0x10325476;
  let h4 = 0xc3d2e1f0;
  const words = new Uint32Array(80);
  for (let offset = 0; offset < paddedLength; offset += 64) {
    for (let index = 0; index < 16; index++) {
      words[index] = view.getUint32(offset + index * 4, false);
    }
    for (let index = 16; index < 80; index++) {
      words[index] = rotateLeft(words[index - 3] ^ words[index - 8]
        ^ words[index - 14] ^ words[index - 16], 1);
    }

    let a = h0;
    let b = h1;
    let c = h2;
    let d = h3;
    let e = h4;
    for (let index = 0; index < 80; index++) {
      let mixed;
      let constant;
      if (index < 20) {
        mixed = (b & c) | (~b & d);
        constant = 0x5a827999;
      } else if (index < 40) {
        mixed = b ^ c ^ d;
        constant = 0x6ed9eba1;
      } else if (index < 60) {
        mixed = (b & c) | (b & d) | (c & d);
        constant = 0x8f1bbcdc;
      } else {
        mixed = b ^ c ^ d;
        constant = 0xca62c1d6;
      }
      const next = (rotateLeft(a, 5) + mixed + e + constant + words[index]) >>> 0;
      e = d;
      d = c;
      c = rotateLeft(b, 30);
      b = a;
      a = next;
    }
    h0 = (h0 + a) >>> 0;
    h1 = (h1 + b) >>> 0;
    h2 = (h2 + c) >>> 0;
    h3 = (h3 + d) >>> 0;
    h4 = (h4 + e) >>> 0;
  }

  const digest = new Uint8Array(20);
  const output = new DataView(digest.buffer);
  output.setUint32(0, h0, false);
  output.setUint32(4, h1, false);
  output.setUint32(8, h2, false);
  output.setUint32(12, h3, false);
  output.setUint32(16, h4, false);
  return digest;
}

function rotateLeft(value, distance) {
  return (value << distance | value >>> (32 - distance)) >>> 0;
}

function unsignedInteger(bytes) {
  let value = 0n;
  for (const byte of bytes) value = (value << 8n) | BigInt(byte);
  return value;
}

function fixedInteger(value, length) {
  const result = new Uint8Array(length);
  for (let index = length - 1; index >= 0; index--) {
    result[index] = Number(value & 0xffn);
    value >>= 8n;
  }
  return value === 0n ? result : null;
}

function modPow(value, exponent, modulus) {
  let result = 1n;
  let factor = value % modulus;
  let power = exponent;
  while (power > 0n) {
    if ((power & 1n) !== 0n) result = result * factor % modulus;
    power >>= 1n;
    if (power > 0n) factor = factor * factor % modulus;
  }
  return result;
}
