/**
 * Regression probe for TeaVM's coroutine transformation: a value that TeaVM 0.17's code generator
 * keeps on the operand stack until the method returns, across later suspending calls inside
 * {@code if} blocks. The shape of the game's {@code Entity.updateFluidInteraction}, whose function
 * failed to compile with TeaVM 0.17.0 ("not enough arguments on the stack for block"): its first
 * result stays on the stack to the {@code return}, and every coroutine state block but one passed
 * it on. And the shape of Netty's {@code AbstractUnsafe.close}: an if/else after a suspending call
 * whose then arm ends early, which ran the else arm too (a null executor's {@code execute}).
 * Prints "probe passed" when each call returns what it should.
 */
public final class SuspendingConditionProbe {

    /** Suspends (Thread.sleep is a suspension point), then answers. */
    static boolean suspendThenAnswer(boolean answer) {
        try {
            Thread.sleep(0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return answer;
    }

    static final class Interaction {
        final StringBuilder log = new StringBuilder();

        boolean update(Entity entity, boolean pushed) {
            log.append("update:").append(pushed).append(' ');
            return suspendThenAnswer(entity.inFluid);
        }

        boolean isInFluid(String tag) {
            return suspendThenAnswer(tag.equals("water"));
        }

        void applyCurrentTo(String tag, Entity entity, double scale) {
            suspendThenAnswer(true);
            log.append(tag).append(':').append(scale).append(' ');
        }
    }

    static final class Attributes {
        Object get(String key) {
            return suspendThenAnswer(key.equals("fast")) ? Boolean.TRUE : Boolean.FALSE;
        }
    }

    static class Entity {
        final Interaction interaction = new Interaction();
        final Attributes attributes = new Attributes();
        final boolean inFluid;
        boolean wasTouchingWater;
        boolean firstTick;
        int falls;
        int splashes;

        Entity(boolean inFluid) {
            this.inFluid = inFluid;
        }

        boolean isPushedByFluid() {
            return suspendThenAnswer(true);
        }

        void resetFallDistance() {
            suspendThenAnswer(true);
            falls++;
        }

        void doWaterSplashEffect() {
            suspendThenAnswer(true);
            splashes++;
        }

        Attributes attributes() {
            suspendThenAnswer(true);
            return attributes;
        }

        boolean updateFluidInteraction() {
            boolean inAnyFluid = this.interaction.update(this, !this.isPushedByFluid());
            boolean inWater = this.interaction.isInFluid("water");
            boolean inLava = this.interaction.isInFluid("lava");
            if (inWater) {
                this.resetFallDistance();
                if (!this.wasTouchingWater && !this.firstTick) {
                    this.doWaterSplashEffect();
                }
            }

            this.wasTouchingWater = inWater;
            if (this.isPushedByFluid()) {
                if (inWater) {
                    this.interaction.applyCurrentTo("water", this, 0.014);
                }
                if (inLava) {
                    double scale = (Boolean) this.attributes().get("fast") ? 0.007 : 0.0023;
                    this.interaction.applyCurrentTo("lava", this, scale);
                }
            }

            return inAnyFluid;
        }
    }

    /** Like Netty's close: an executor that may be null, then arms that each suspend. */
    static final class Closer {
        final StringBuilder log = new StringBuilder();
        boolean inFlush;

        java.util.concurrent.Executor prepareToClose(boolean withExecutor) {
            return suspendThenAnswer(withExecutor) ? Runnable::run : null;
        }

        void close(boolean withExecutor, boolean wasActive) {
            java.util.concurrent.Executor executor = prepareToClose(withExecutor);
            if (executor != null) {
                executor.execute(() -> log.append("executor "));
            } else {
                suspendThenAnswer(true);
                log.append("closed ");
                if (inFlush) {
                    suspendThenAnswer(wasActive);
                    log.append("later ");
                } else {
                    suspendThenAnswer(wasActive);
                    log.append("now ");
                }
            }
        }
    }

    public static void main(String[] args) {
        Closer closer = new Closer();
        closer.close(false, true);
        closer.inFlush = true;
        closer.close(false, false);
        closer.close(true, true);
        String closes = closer.log.toString().trim();
        if (!closes.equals("closed now closed later executor")) {
            System.out.println("probe failed: closes [" + closes + "]");
            return;
        }

        Entity wet = new Entity(true);
        Entity dry = new Entity(false);
        boolean first = wet.updateFluidInteraction();
        boolean second = dry.updateFluidInteraction();
        String log = wet.interaction.log.toString().trim();
        if (first && !second && wet.falls == 1 && wet.splashes == 1 && wet.wasTouchingWater
                && log.equals("update:false water:0.014")) {
            System.out.println("probe passed");
        } else {
            System.out.println("probe failed: " + first + " " + second + " " + wet.falls + " " + wet.splashes
                    + " [" + log + "]");
        }
    }
}
