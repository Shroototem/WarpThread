package shroototem.warpthread.client.layer2;

import com.mojang.text2speech.Narrator;

public final class LazyNarrator implements Narrator {
	private final Object initLock = new Object();
	private volatile Narrator delegate;

	public Narrator ensureInitialized() {
		Narrator existing = this.delegate;
		if (existing != null) {
			return existing;
		}
		synchronized (this.initLock) {
			existing = this.delegate;
			if (existing != null) {
				return existing;
			}
			Narrator resolved;
			try {
				resolved = Narrator.getNarrator();
			} catch (Throwable ignored) {
				resolved = Narrator.EMPTY;
			}
			this.delegate = resolved != null ? resolved : Narrator.EMPTY;
			return this.delegate;
		}
	}

	//? if >=1.21.5 {
	@Override
	public void say(String msg, boolean interrupt, float volume) {
		ensureInitialized().say(msg, interrupt, volume);
	}
	//?} else {
	/*@Override
	public void say(String msg, boolean interrupt) {
		ensureInitialized().say(msg, interrupt);
	}
	*///?}

	@Override
	public void clear() {
		Narrator existing = this.delegate;
		if (existing != null) {
			existing.clear();
		}
	}

	@Override
	public boolean active() {
		Narrator existing = this.delegate;
		return existing != null && existing.active();
	}

	@Override
	public void destroy() {
		Narrator existing = this.delegate;
		if (existing != null) {
			existing.destroy();
		}
	}
}
