#!/usr/bin/env python3
"""Instrument a disposable CI checkout; never run on an installed mod or real token."""
from pathlib import Path

source = Path('src/main/java/dev/sessionmanager/SessionManagerClient.java')
text = source.read_text()
needle = '        ClientTickEvents.END_CLIENT_TICK.register(client -> {\n'
assert text.count(needle) == 1
smoke = '''            if (client.gui.screen() != null) {
                try {
                    System.out.println("SESSION_MANAGER_INITIAL_SCREEN " + client.gui.screen().getClass().getName());
                    var join = new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(new TitleScreen());
                    client.setScreenAndShow(join);
                    boolean button = join.children().stream().anyMatch(child -> child instanceof net.minecraft.client.gui.components.Button b
                            && b.getMessage().getString().equals("Session Tokens") && b.getX() == 5 && b.getY() == 5);
                    if (!button) throw new AssertionError("Top-left multiplayer button missing");
                    client.setScreenAndShow(new TokenScreen(join));
                    var apply = SessionManagerClient.class.getDeclaredMethod("apply", Minecraft.class, ProfileService.Profile.class, String.class);
                    apply.setAccessible(true);
                    apply.invoke(null, client, new ProfileService.Profile("SmokeTest", java.util.UUID.randomUUID()), "fake-test-token");
                    if (!client.getUser().getName().equals("SmokeTest")) throw new AssertionError("User was not updated");
                    System.out.println("SESSION_MANAGER_CLIENT_SMOKE_OK");
                    System.exit(0);
                } catch (Throwable error) {
                    error.printStackTrace();
                    System.exit(2);
                }
            }
'''
source.write_text(text.replace(needle, needle + smoke))
