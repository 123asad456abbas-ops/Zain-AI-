import fs from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { checkBalancedDelimiters, validateModProject } from './modValidator';

test('checkBalancedDelimiters passes valid Java with braces inside strings and comments', () => {
  const sample = `
    package com.zainai.test;
    class Sample {
      // ignore {
      String s = "} not a close brace";
      String block = """
        { unmatched text block ok
      """;
      void run() { System.out.println(s); }
    }
  `;
  assert.equal(checkBalancedDelimiters(sample), null);
});

test('checkBalancedDelimiters flags real mismatch', () => {
  const broken = `class Broken { void test() { if (true) { } }`;
  assert.match(checkBalancedDelimiters(broken) ?? '', /Unclosed/);
});

test('Zain AI Forge 1.20.1 mod project passes full static integrity verification', () => {
  const modRoot = path.resolve(process.cwd(), 'mod/zain-ai');
  const report = validateModProject(modRoot);
  if (!report.passed) {
    console.error('Validation issues:', JSON.stringify(report.issues, null, 2));
  }
  assert.equal(report.passed, true);
  assert.ok(report.javaFileCount >= 29, `Expected >= 29 Java files, got ${report.javaFileCount}`);
  assert.equal(report.issues.filter((i) => i.severity === 'error').length, 0);
});

test('Zain AI includes emotion emotes, echo guard, transcript merge, chat memory, and chest refill', () => {
  const modRoot = path.resolve(process.cwd(), 'mod/zain-ai/src/main/java/com/zainai');
  assert.ok(fs.existsSync(path.join(modRoot, 'entity/ZainEmote.java')));
  const liveClient = fs.readFileSync(path.join(modRoot, 'ai/GeminiLiveClient.java'), 'utf8');
  assert.match(liveClient, /set_mood/);
  assert.match(liveClient, /play_emote/);
  const capture = fs.readFileSync(path.join(modRoot, 'ai/AudioCaptureService.java'), 'utf8');
  assert.match(capture, /isPushToTalkMode/);
  assert.match(capture, /effectiveThreshold/);
  const cache = fs.readFileSync(path.join(modRoot, 'client/ClientZainCache.java'), 'utf8');
  assert.match(cache, /appendStreamingTranscript/);
  const chatPkt = fs.readFileSync(path.join(modRoot, 'network/C2SZainChatPacket.java'), 'utf8');
  assert.match(chatPkt, /RECENT_HISTORY/);
  assert.match(chatPkt, /MOOD_TAG/);
  const smeltGoal = fs.readFileSync(path.join(modRoot, 'entity/ai/ZainSmeltAndStoreGoal.java'), 'utf8');
  assert.match(smeltGoal, /refillEssentialsFromChest/);
  const model = fs.readFileSync(path.join(modRoot, 'client/ZainModel.java'), 'utf8');
  assert.match(model, /CELEBRATE/);
  assert.match(model, /WAVE/);
});

