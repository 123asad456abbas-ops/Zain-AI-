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
  assert.match(model, /EAT/);
});

test('Zain AI includes normal chat integration, voice resampling, real item transfer, and expanded commands', () => {
  const modRoot = path.resolve(process.cwd(), 'mod/zain-ai/src/main/java/com/zainai');
  assert.ok(fs.existsSync(path.join(modRoot, 'event/ZainChatEvents.java')));
  const chatEvents = fs.readFileSync(path.join(modRoot, 'event/ZainChatEvents.java'), 'utf8');
  assert.match(chatEvents, /ServerChatEvent/);
  assert.match(chatEvents, /processPlayerMessage/);

  const entity = fs.readFileSync(path.join(modRoot, 'entity/ZainEntity.java'), 'utf8');
  assert.match(entity, /giveItemToOwner/);
  assert.match(entity, /setForcedCombatTargetByName/);
  assert.match(entity, /setHomeHere/);
  assert.match(entity, /returnHome/);
  assert.match(entity, /isShiftKeyDown/);

  const capture = fs.readFileSync(path.join(modRoot, 'ai/AudioCaptureService.java'), 'utf8');
  assert.match(capture, /convertTo16kMonoLE/);
  const playback = fs.readFileSync(path.join(modRoot, 'ai/AudioPlaybackService.java'), 'utf8');
  assert.match(playback, /convertFrom24kMonoLE/);
  const liveClient = fs.readFileSync(path.join(modRoot, 'ai/GeminiLiveClient.java'), 'utf8');
  assert.match(liveClient, /onMessage\(ByteBuffer/);
  assert.match(liveClient, /give_item/);
  assert.match(liveClient, /collect_resource/);

  const commands = fs.readFileSync(path.join(modRoot, 'command/ZainCommands.java'), 'utf8');
  assert.match(commands, /Commands\.literal\("inv"\)/);
  assert.match(commands, /Commands\.literal\("give"\)/);
  assert.match(commands, /Commands\.literal\("collect"\)/);
  assert.match(commands, /Commands\.literal\("attack"\)/);
  assert.match(commands, /Commands\.literal\("home"\)/);

  const cache = fs.readFileSync(path.join(modRoot, 'client/ClientZainCache.java'), 'utf8');
  assert.match(cache, /notifyVoiceStatusChange/);
  assert.match(cache, /setDiagnosticListener/);
});

test('Zain AI includes auto-join, anti-duplicate respawn, block bridging/parkour, and native OS media upload', () => {
  const modRoot = path.resolve(process.cwd(), 'mod/zain-ai/src/main/java/com/zainai');
  assert.ok(fs.existsSync(path.join(modRoot, 'event/ZainLifecycleEvents.java')));
  const lifecycle = fs.readFileSync(path.join(modRoot, 'event/ZainLifecycleEvents.java'), 'utf8');
  assert.match(lifecycle, /PlayerLoggedInEvent/);
  assert.match(lifecycle, /EntityJoinLevelEvent/);
  assert.match(lifecycle, /ServerTickEvent/);
  assert.match(lifecycle, /findByUuidAcrossLevels/);

  assert.ok(fs.existsSync(path.join(modRoot, 'entity/ai/ZainBlockNavigator.java')));
  const nav = fs.readFileSync(path.join(modRoot, 'entity/ai/ZainBlockNavigator.java'), 'utf8');
  assert.match(nav, /tryBridgeGap/);
  assert.match(nav, /tryPillarOrStepUp/);
  assert.match(nav, /tryParkourJump/);
  assert.match(nav, /isDangerousEdge/);
  assert.match(nav, /findBuildableBlockSlot/);

  const config = fs.readFileSync(path.join(modRoot, 'config/ZainConfig.java'), 'utf8');
  assert.match(config, /autoJoinOnWorldLoad/);
  assert.match(config, /autoRespawnOnDeath/);
  assert.match(config, /respawnDelaySeconds/);
  assert.match(config, /keepInventoryOnDeath/);

  const entity = fs.readFileSync(path.join(modRoot, 'entity/ZainEntity.java'), 'utf8');
  assert.match(entity, /findSafeSpawnNear/);
  assert.match(entity, /spawnAtSafeLocation/);
  assert.match(entity, /scheduleRespawn/);

  const model = fs.readFileSync(path.join(modRoot, 'client/ZainModel.java'), 'utf8');
  assert.match(model, /onClimbable/);
  assert.match(model, /isInWater/);
  assert.match(model, /isSprinting/);
  assert.match(model, /crouching/);

  const screen = fs.readFileSync(path.join(modRoot, 'client/ZainScreen.java'), 'utf8');
  assert.match(screen, /tinyfd_openFileDialog/);
  assert.match(screen, /onFilesDrop/);
  assert.match(screen, /webp/);
  assert.match(screen, /mp4/);
});
