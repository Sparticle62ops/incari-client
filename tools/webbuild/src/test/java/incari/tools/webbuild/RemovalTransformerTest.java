package incari.tools.webbuild;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RemovalTransformerTest {

    @Test
    void teavmLambdaClassesAreNeverMissing() {
        assertThat(RemovalTransformer.isGenerated("com.mojang.realmsclient.client.RealmsClient$<clinit>$lambda$_63_0"))
                .isTrue();
        assertThat(RemovalTransformer.isGenerated("net.example.Thing$run$lambda$_2_11"))
                .isTrue();
        assertThat(RemovalTransformer.isGenerated("net.example.Thing$lambda")).isFalse();
        assertThat(RemovalTransformer.isGenerated("net.example.Thing")).isFalse();
    }

    @Test
    void teavmAtomicUpdaterClassesAreNeverMissing() {
        assertThat(RemovalTransformer.isGenerated("io.netty.util.internal.RefCnt$value$_AtomicUpdater$"))
                .isTrue();
        assertThat(RemovalTransformer.isGenerated("net.example.Thing$_AtomicUpdater$Other"))
                .isFalse();
    }

    @Test
    void teavmAnnotationClassesAreNeverMissing() {
        assertThat(RemovalTransformer.isGenerated("io.netty.channel.ChannelHandler$Sharable$$_impl"))
                .isTrue();
        assertThat(RemovalTransformer.isGenerated("net.example.Thing$$_implementation"))
                .isFalse();
    }

    @Test
    void teavmPatternLiteralMembersAreNeverMissingFromTheirOwnClass() {
        String owner = "io.netty.util.internal.PlatformDependent";
        assertThat(RemovalTransformer.isGeneratedMember(owner, "patternLiteral$1", owner))
                .isTrue();
        assertThat(RemovalTransformer.isGeneratedMember(owner, "patternLiteralCache$0", owner))
                .isTrue();
        // Only the class TeaVM adds them to: another class's are still checked.
        assertThat(RemovalTransformer.isGeneratedMember(owner, "patternLiteral$1", "net.example.Thing"))
                .isFalse();
        assertThat(RemovalTransformer.isGeneratedMember(owner, "patternLiteral", owner))
                .isFalse();
        assertThat(RemovalTransformer.isGeneratedMember(owner, "patternLiteral$1x", owner))
                .isFalse();
    }
}
