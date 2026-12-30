package com.hyeep.createdeepseafix;

/**
 * Duck interface added to {@code FloaterBlockEntity} by the mixin.  It exposes the
 * per-block-entity fix state without relying on reflection or per-tick maps.
 */
public interface DshFloaterAccess {
    DshFloaterState dsh$state();
}
