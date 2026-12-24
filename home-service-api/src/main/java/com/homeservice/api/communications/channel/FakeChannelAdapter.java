package com.homeservice.api.communications.channel;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.communications.NotificationChannel;

/**
 * A channel adapter that sends nothing: it records every call in memory (the most recent
 * {@value #CAPACITY}) and accepts it, unless a test has scripted another answer for the address.
 * For the local and test profiles only; it never logs addresses or text.
 * <p>
 * By default it does <em>not</em> drop repeats with the same idempotency key, so a test sees every
 * call the module makes: a message sent twice is recorded twice.
 */
public abstract class FakeChannelAdapter implements ChannelAdapter {

	static final int CAPACITY = 1000;

	private static final Logger log = LoggerFactory.getLogger(FakeChannelAdapter.class);

	private final NotificationChannel channel;

	private final Deque<OutboundMessage> calls = new ConcurrentLinkedDeque<>();

	private final Map<String, Deque<Behaviour>> scripts = new ConcurrentHashMap<>();

	private final AtomicBoolean deduplicatesRepeats = new AtomicBoolean(false);

	/** Idempotency keys of calls made while a database transaction was active, which must not happen. */
	private final Set<UUID> callsInsideATransaction = ConcurrentHashMap.newKeySet();

	protected FakeChannelAdapter(NotificationChannel channel) {
		this.channel = channel;
	}

	@Override
	public NotificationChannel channel() {
		return channel;
	}

	@Override
	public boolean deduplicatesRepeats() {
		return deduplicatesRepeats.get();
	}

	@Override
	public SendResult send(OutboundMessage message) {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			callsInsideATransaction.add(message.idempotencyKey());
		}
		calls.addLast(message);
		while (calls.size() > CAPACITY) {
			calls.pollFirst();
		}
		Behaviour behaviour = nextBehaviour(message.address());
		log.debug("Fake {} adapter called for delivery {}", channel, message.idempotencyKey());
		return switch (behaviour) {
			case Respond respond -> respond.result();
			case UnknownOutcome unknown -> throw new IllegalStateException("simulated unknown outcome");
			case Pause pause -> {
				pause.entered().countDown();
				await(pause.release());
				yield accepted(message);
			}
			case Accept accept -> accepted(message);
		};
	}

	private static SendResult accepted(OutboundMessage message) {
		return SendResult.accepted("fake-" + message.idempotencyKey());
	}

	private Behaviour nextBehaviour(String address) {
		Deque<Behaviour> script = scripts.get(address);
		if (script == null) {
			return new Accept();
		}
		synchronized (script) {
			Behaviour next = script.pollFirst();
			return (next != null) ? next : new Accept();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("simulated pause was never released");
			}
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("interrupted during a simulated pause", interrupted);
		}
	}

	// Test hooks.

	/** Every call made for this address, oldest first. */
	public List<OutboundMessage> callsTo(String address) {
		return calls.stream().filter(message -> message.address().equals(address)).toList();
	}

	/**
	 * Whether the call for this idempotency key was made while a database transaction was active
	 * on the calling thread. A provider call must hold no transaction or connection.
	 */
	public boolean wasCalledInsideATransaction(UUID idempotencyKey) {
		return callsInsideATransaction.contains(idempotencyKey);
	}

	/** The next calls for this address answer these results, in order; later calls are accepted. */
	public void script(String address, SendResult... results) {
		for (SendResult result : results) {
			append(address, new Respond(result));
		}
	}

	/** The next call for this address throws, as a call whose outcome is unknown does. */
	public void scriptUnknownOutcome(String address) {
		append(address, new UnknownOutcome());
	}

	/**
	 * The next call for this address counts down {@code entered}, then waits for {@code release}
	 * before it accepts the message: a slow provider.
	 */
	public void scriptPause(String address, CountDownLatch entered, CountDownLatch release) {
		append(address, new Pause(entered, release));
	}

	/** Makes the fake drop repeats (or not), as a provider that deduplicates by key does. */
	public void setDeduplicatesRepeats(boolean deduplicates) {
		deduplicatesRepeats.set(deduplicates);
	}

	/** Forgets the scripts and calls for this address. */
	public void forget(String address) {
		scripts.remove(address);
		calls.removeIf(message -> message.address().equals(address));
	}

	private void append(String address, Behaviour behaviour) {
		Deque<Behaviour> script = scripts.computeIfAbsent(address, key -> new ArrayDeque<>());
		synchronized (script) {
			script.addLast(behaviour);
		}
	}

	private sealed interface Behaviour {

	}

	private record Accept() implements Behaviour {

	}

	private record Respond(SendResult result) implements Behaviour {

	}

	private record UnknownOutcome() implements Behaviour {

	}

	private record Pause(CountDownLatch entered, CountDownLatch release) implements Behaviour {

	}

}
