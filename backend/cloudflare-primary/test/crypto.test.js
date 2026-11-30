import assert from "node:assert/strict";
import { generateKeyPairSync, sign } from "node:crypto";
import test from "node:test";

import {
  certificatePayload,
  issueToken,
  hmac,
  sha1,
  validRsaSubjectPublicKeyInfo,
  verifyMinecraftCertificate,
  verifyRsaSha256,
  verifyToken
} from "../src/crypto.js";

test('HMAC cache coalesces key import and preserves rotated-secret results',async()=>{
  const original=crypto.subtle.importKey;let calls=0;
  crypto.subtle.importKey=function(...args){calls++;return original.apply(this,args);};
  try {
    const secret='cache-test-'+crypto.randomUUID();
    const values=await Promise.all(Array.from({length:5},()=>hmac(secret,'value')));
    assert.equal(calls,1);assert.equal(new Set(values).size,1);
    const changed=await hmac(secret+'-rotated','value');assert.notEqual(changed,values[0]);
    for(let i=0;i<12;i++)await hmac(secret+i,'value');
    assert.equal(await hmac(secret,'value'),values[0]);
  } finally {crypto.subtle.importKey=original;}
});

test("matches the standard SHA-1 digest without runtime legacy-crypto support", () => {
  const digest = Buffer.from(sha1(new TextEncoder().encode("abc"))).toString("hex");
  assert.equal(digest, "a9993e364706816aba3e25717850c26c9cd0d89d");
});

test("issues opaque short-lived sessions without embedding a Minecraft UUID", async () => {
  const env = { AUTH_TOKEN_SECRET: "test-secret-that-is-long-enough" };
  const uuid = "0123456789abcdef0123456789abcdef";
  const subject = "opaque-subject-value-which-is-not-the-uuid";
  const token = await issueToken(env, subject);
  assert.equal(token.includes(uuid), false);
  assert.equal((await verifyToken(env, `Bearer ${token}`)).sub, subject);
  assert.equal(await verifyToken(env, `Bearer ${token}x`), null);
});

test("builds Mojang profile-certificate payload in big-endian wire order", () => {
  const uuid = "00112233445566778899aabbccddeeff";
  const key = Buffer.from([1, 2, 3, 4]).toString("base64");
  const payload = certificatePayload(uuid, 0x0102030405060708n, key);
  assert.deepEqual([...payload.slice(0, 16)],
    [0, 17, 34, 51, 68, 85, 102, 119, 136, 153, 170, 187, 204, 221, 238, 255]);
  assert.deepEqual([...payload.slice(16, 24)], [1, 2, 3, 4, 5, 6, 7, 8]);
  assert.deepEqual([...payload.slice(24)], [1, 2, 3, 4]);
});

test("verifies Minecraft-compatible SHA-1 and SHA-256 RSA signatures", async () => {
  const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  const encoded = publicKey.export({ format: "der", type: "spki" });
  assert.equal(validRsaSubjectPublicKeyInfo(encoded), true);
  assert.equal(validRsaSubjectPublicKeyInfo(encoded.subarray(1)), false);
  const payload = new TextEncoder().encode("SafariUtils authentication contract");
  const sha1 = sign("RSA-SHA1", payload, privateKey);
  assert.equal(await verifyMinecraftCertificate(encoded, sha1, payload), true);
  assert.equal(await verifyMinecraftCertificate(encoded, sha1,
    new TextEncoder().encode("different")), false);
  const sha256 = sign("RSA-SHA256", payload, privateKey);
  assert.equal(await verifyRsaSha256(encoded, sha256, payload), true);
  assert.equal(await verifyRsaSha256(encoded, sha256,
    new TextEncoder().encode("different")), false);
});
