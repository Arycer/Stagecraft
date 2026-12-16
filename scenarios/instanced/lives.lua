-- Level lives and per-player checkpoints (Instanced F6) with two start points (I1), on one server.
-- A death with lives left respawns inside the same instance: at the drawn start until a checkpoint is reached, then
-- at the checkpoint; the last life takes the player out. Requires Instanced, the Stagecraft host and a creative OP;
-- uses the empty test area around 0,64,0 like marker-portals.lua.
local run = 'lives_' .. stage.run_id
local level = 'stagecraft:' .. run
local created = false
local type_json = [[{"height":384,"min_y":-64,"logical_height":384,"ultrawarm":false,"natural":false,"piglin_safe":false,"respawn_anchor_works":false,"bed_works":false,"has_raids":false,"has_skylight":false,"has_ceiling":true,"coordinate_scale":1.0,"ambient_light":0.0,"effects":"minecraft:the_end","infiniburn":"#minecraft:infiniburn_overworld","monster_spawn_light_level":0,"monster_spawn_block_light_limit":0}]]
local dimension = 'instanced:level/' .. level:gsub(':', '/')
local function command(text) stage.command(text) end
-- Waits for the respawn that follows a death to put the player back in the level at x, z. Right after the death the
-- client may still show where it died, so a single read is not enough.
local function back_inside(x, z, what)
  for _ = 1, 60 do
    stage.wait(0.25)
    local player = stage.player()
    if player.dimension == dimension and player.health > 0
        and math.abs(player.x - x) < 1.2 and math.abs(player.z - z) < 1.2 then return end
  end
  local player = stage.player()
  error(what .. ': at ' .. player.dimension .. ' ' .. player.x .. ' ' .. player.z .. ', expected ' .. x .. ' ' .. z)
end

local ok, failure = pcall(function()
  stage.step('a level with two starts, a checkpoint and three lives', function()
    assert(stage.host_available(), 'Enable the Stagecraft host on the test server')
    command('gamemode creative')
    stage.fly(true)
    command('execute in minecraft:overworld run tp @s 0.5 65 -2.5')
    stage.wait(3)
    stage.assert_empty(-2-stage.origin.x,63-stage.origin.y,-4-stage.origin.z,15-stage.origin.x,70-stage.origin.y,10-stage.origin.z)
    command('fill -2 63 -4 15 63 10 minecraft:stone')
    command('fill 0 64 0 9 64 9 minecraft:stone')
    command('setblock 1 65 1 instanced:start_point[facing=south]')
    command('setblock 8 65 1 instanced:start_point[facing=south]')
    command('setblock 4 65 8 instanced:marker[facing=north]{MarkerId:"checkpoint_a"}')
    command('setblock -1 64 -1 instanced:capture{Offset:[I;1,0,1],Size:[I;10,5,10],Target:"schematics",Path:"'..run..'/level.schem",Entities:0b}')
    -- The server must see the player next to the capture block.
    command('execute in minecraft:overworld run tp @s 0.5 65 -2.5')
    stage.wait(1)
    command('instanced capture -1 64 -1')
    stage.expect_chat('Capturado|Captured', 30)
    stage.instanced_save_level(level, '{"name":"Vidas E2E","dimension":{"type":'..type_json..'},"schematic":{"file":"schematics/'..run..'/level.schem"},"grid":{"margin_chunks":0},"lives":{"count":3,"checkpoint_marker":"checkpoint","checkpoint_radius":2}}')
    created = true
    stage.poll('instanced level list', level..' (?:activo|active) .*dimensi[oó]n loaded', 60)
    command('instanced level pregen '..level..' 1')
    stage.poll('instanced slot list '..level, 'ready 1', 60)
    command('setblock 12 64 0 instanced:entrance_portal{Level:"'..level..'",Exit:{Dimension:"minecraft:overworld",Pos:[14.5d,64.0d,-2.5d],Yaw:0f,Pitch:0f}}')
    command('gamerule doImmediateRespawn true')
  end)

  local start, checkpoint
  stage.step('enter by one of the two starts', function()
    command('instanced instance resetcap @s')
    stage.expect_chat('reiniciado|reset', 10)
    command('gamemode survival')
    command('tp @s 12.5 64 0.5')
    stage.expect_chat('Entras en Vidas E2E|You enter Vidas E2E', 15)
    stage.wait(1)
    stage.assert_dimension(dimension)
    start = stage.player()
  end)

  stage.step('a death before any checkpoint respawns at the start', function()
    command('tp @s ' .. (start.x + 1) .. ' ' .. start.y .. ' ' .. (start.z + 3))
    stage.wait(0.5)
    command('kill @s')
    stage.expect_key('chat.instanced.vidas_restantes', 15)
    back_inside(start.x, start.z, 'first respawn')
  end)

  stage.step('walking to the checkpoint marks it', function()
    -- The start drawn was (1,1) or (8,1) of the schematic; the checkpoint is at (4,8).
    for _, dx in ipairs({3, -4}) do
      local x, z = start.x + dx, start.z + 7
      command('tp @s ' .. x .. ' ' .. start.y .. ' ' .. z)
      if pcall(stage.expect_key, 'chat.instanced.checkpoint_alcanzado', 3) then
        checkpoint = { x = x, z = z }
        break
      end
    end
    assert(checkpoint, 'no checkpoint reached at either candidate')
  end)

  stage.step('the next death respawns at the checkpoint', function()
    command('tp @s ' .. start.x .. ' ' .. start.y .. ' ' .. start.z)
    stage.wait(0.5)
    command('kill @s')
    stage.expect_key('chat.instanced.vidas_restantes', 15)
    back_inside(checkpoint.x, checkpoint.z, 'respawn at the checkpoint')
  end)

  stage.step('the last life takes the player out', function()
    command('kill @s')
    stage.expect_key('chat.instanced.sin_vidas', 15)
    for _ = 1, 40 do
      stage.wait(0.25)
      if stage.player().dimension ~= dimension then return end
    end
    error('still in the level after the last life')
  end)
end)

pcall(stage.close)
pcall(command, 'gamerule doImmediateRespawn false')
pcall(command, 'gamemode creative')
pcall(command, 'execute in minecraft:overworld run tp @s 14.5 64 -2.5')
if created then pcall(function() command('instanced level delete '..level); stage.expect_chat('borrado|deleted', 20) end) end
pcall(stage.host, 'file.delete', {path='config/instanced/schematics/'..run, recursive=true})
pcall(stage.host, 'file.delete', {path='config/instanced/levels/stagecraft/'..run..'.json'})
pcall(command, 'execute in minecraft:overworld run fill -2 63 -4 15 70 10 minecraft:air')
if not ok then error(failure, 0) end
