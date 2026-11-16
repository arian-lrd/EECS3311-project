package ca.yorku.eecs3311.huntassist;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HuntAssistLauncherTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path temporary;
    @Test void usesSavedLocalModelWithExplicitEnvironmentOverride() throws Exception {
        assertThat(HuntAssistLauncher.localModel(temporary, null)).isEmpty();
        java.nio.file.Files.writeString(temporary.resolve("settings.properties"), "ollama.model=qwen3:4b\n");
        assertThat(HuntAssistLauncher.localModel(temporary, null)).isEqualTo("qwen3:4b");
        assertThat(HuntAssistLauncher.localModel(temporary, "another:tag")).isEqualTo("another:tag");
        assertThat(HuntAssistLauncher.localModel(temporary, "")).isEmpty();
    }
    @Test
    void defaultsToConversationWithNoCommandEvenWhenOnlyAStoreIsSelected() {
        assertThat(HuntAssistLauncher.defaultToChat(new String[0])).containsExactly("chat");
        assertThat(HuntAssistLauncher.defaultToChat(new String[] {"--store", "demo"}))
                .containsExactly("--store", "demo", "chat");
        assertThat(HuntAssistLauncher.defaultToChat(new String[] {"--store=demo", "--format=table"}))
                .containsExactly("--store=demo", "--format=table", "chat");
    }

    @Test
    void preservesHelpAndExplicitCommands() {
        assertThat(HuntAssistLauncher.defaultToChat(new String[] {"--help"})).containsExactly("--help");
        assertThat(HuntAssistLauncher.defaultToChat(new String[] {"--store", "demo", "serve"}))
                .containsExactly("--store", "demo", "serve");
    }
}
