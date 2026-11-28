package net.instaslate.client;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;

// No Cloth imports: this entrypoint must also run with Cloth Config completely absent.
public class ClothNoticeClientTest implements FabricClientGameTest {
    private TitleScreen parent;

    @Override
    public void runTest(ClientGameTestContext context) {
        for (String version : new String[]{"26.1.154", "26.3.159"}) {
            if (compatible(version)) {
                throw new AssertionError("Older Cloth Config must be rejected: " + version);
            }
        }
        for (String version : new String[]{"26.4.0-alpha.1", "26.4.160"}) {
            if (!compatible(version)) {
                throw new AssertionError("26.4 Cloth Config must be accepted: " + version);
            }
        }
        if (InstaSlateModMenuIntegration.hasCompatibleClothConfig()) {
            throw new AssertionError("Notice tests require missing or older Cloth Config");
        }
        context.runOnClient(client -> {
            parent = new TitleScreen();
            var screen = new InstaSlateModMenuIntegration().getModConfigScreenFactory().create(parent);
            if (!(screen instanceof AlertScreen)) {
                throw new AssertionError("Missing or older Cloth Config must show an AlertScreen");
            }
            client.setScreenAndShow(screen);
        });
        context.waitTicks(3);
        context.takeScreenshot(FabricLoader.getInstance().isModLoaded("cloth-config")
                ? "instaslate-outdated-cloth-notice" : "instaslate-missing-cloth-notice");
        context.runOnClient(client -> {
            var button = client.gui.screen().children().stream().filter(Button.class::isInstance)
                    .map(Button.class::cast).findFirst().orElseThrow();
            button.onPress(new KeyEvent(257, 0, 0, false));
            if (client.gui.screen() != parent) {
                throw new AssertionError("Notice confirmation must return to its parent screen");
            }
        });
    }

    private static boolean compatible(String version) {
        try {
            return InstaSlateModMenuIntegration.isCompatibleClothConfigVersion(Version.parse(version));
        } catch (VersionParsingException exception) {
            throw new AssertionError(exception);
        }
    }
}
