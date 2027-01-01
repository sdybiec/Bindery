/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.net4j.util.io.ExtendedDataInputStream;
import org.eclipse.net4j.util.io.ExtendedDataOutputStream;

/**
 * Keeps the uncommitted edits of one document in a file, so that they outlast a crash (EDOC-409; 02-engines.md, CDO
 * engine, Recovery files).
 * <p>
 * Each document that has edits has a folder of its own, whose lock says that the document is open. A folder that nobody
 * has locked is left over from a program that ended without closing its document.
 * <p>
 * Nothing here waits for a view's lock while it has this object's.
 */
final class CdoRecovery {

	private static final System.Logger LOG = System.getLogger(CdoRecovery.class.getName());

	/** How long after a change the file is written. */
	private static final Duration DELAY = Duration.ofSeconds(2);
	/** Writing takes no more than one part in this many of the time. */
	private static final int SHARE = 10;
	/** How old a folder without edits is when it is cleared away: a younger one may be about to get some. */
	private static final Duration UNUSED = Duration.ofDays(1);

	private static final String EDITS = "edits";
	private static final String LOCK = "lock";
	private static final String ATTACHMENTS = "attachments";
	private static final int MAGIC = 0x42434445;
	private static final int FORMAT = 1;

	/** Edits left over from a document that wasn't closed. */
	static final class Leftover {
		private final Place place;
		private final Header header;

		private Leftover(Place place, Header header) {
			this.place = place;
			this.header = header;
		}

		/** @return when the edits were written */
		Instant time() {
			return Instant.ofEpochMilli(header.time);
		}
	}

	/** What a file says of itself, in a form that later formats keep. */
	private record Header(String uri, String branch, String user, long time, int format) {

		boolean isFor(CdoDocument document) {
			return uri.equals(document.getURI().toString()) && branch.equals(branchOf(document))
					&& user.equals(userOf(document));
		}

		static Header read(DataInputStream in) throws IOException {
			if (in.readInt() != MAGIC) {
				throw new IOException("not a recovery file");
			}
			return new Header(in.readUTF(), in.readUTF(), in.readUTF(), in.readLong(), in.readInt());
		}

		void write(DataOutputStream out) throws IOException {
			out.writeInt(MAGIC);
			out.writeUTF(uri);
			out.writeUTF(branch);
			out.writeUTF(user);
			out.writeLong(time);
			out.writeInt(format);
		}
	}

	/** A folder that this program has locked. */
	private record Place(Path folder, FileChannel channel) {

		Path edits() {
			return folder.resolve(EDITS);
		}

		/** @return the folder, locked; or {@code null} if a program has it, or it is gone */
		static Place take(Path folder) throws IOException {
			FileChannel channel = FileChannel.open(folder.resolve(LOCK), StandardOpenOption.CREATE,
					StandardOpenOption.WRITE);
			try {
				FileLock lock = channel.tryLock();
				if (lock != null) {
					return new Place(folder, channel);
				}
			} catch (OverlappingFileLockException e) {
				// This program has it.
			} catch (IOException | RuntimeException e) {
				channel.close();
				throw e;
			}
			channel.close();
			return null;
		}

		void release() {
			try {
				channel.close();
			} catch (IOException e) {
				// The lock ends with the program at the latest.
			}
		}

		/** Deletes the edits first: without them, no program takes the folder for a leftover. */
		void delete() {
			try {
				Files.deleteIfExists(edits());
			} catch (IOException e) {
				LOG.log(Level.WARNING, "Can't delete the recovery file " + edits(), e);
			}
			release();
			try (Stream<Path> files = Files.walk(folder)) {
				for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(file);
				}
			} catch (IOException | RuntimeException e) {
				// What is left holds no edits, and is cleared away later.
			}
		}
	}

	private final CdoDocument document;
	private final Path folder;
	private final AtomicBoolean scheduled = new AtomicBoolean();
	/** Counts what was found out about the edits, in order, to tell which is newer. */
	private final AtomicLong states = new AtomicLong();
	/** The Saves sent to the server that it hasn't answered. Guarded by the view's lock. */
	private final List<byte[]> sentBytes = new ArrayList<>();
	private volatile long lastDuration;
	private volatile boolean closed;
	// Guarded by this.
	private Place place;
	private long written;
	private boolean failed;

	/** @param folder the folder for all documents' recovery files */
	CdoRecovery(CdoDocument document, Path folder) {
		this.document = document;
		this.folder = folder;
	}

	private static String branchOf(CdoDocument document) {
		return document.view().getBranch().getPathName();
	}

	private static String userOf(CdoDocument document) {
		String user = document.view().getSession().getUserID();
		return user == null ? "" : user;
	}

	// --- Writing ---

	/** The model is changing: the file is due soon. */
	void changed() {
		if (!closed && scheduled.compareAndSet(false, true)) {
			long delay = Math.max(DELAY.toNanos(), lastDuration * SHARE);
			CompletableFuture.delayedExecutor(delay, TimeUnit.NANOSECONDS, CdoRecovery::start).execute(() -> {
				scheduled.set(false);
				write(false);
			});
		}
	}

	/** One thread for each: a Save that waits for the server keeps the lock that this needs. */
	private static void start(Runnable work) {
		Thread thread = new Thread(work, "Bindery recovery file");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * A Save is about to be sent. If the program ends before the answer, the file says what was sent.
	 *
	 * @return whether this was recorded, for {@link #refused}
	 */
	boolean saving() {
		int before = sentBytes.size();
		write(true);
		return sentBytes.size() > before;
	}

	/** The server refused what {@link #saving} recorded. */
	void refused() {
		sentBytes.remove(sentBytes.size() - 1);
		write(false);
	}

	/** Writes the file now. */
	void flush() {
		write(false);
	}

	private void write(boolean sending) {
		InternalCDOTransaction transaction = (InternalCDOTransaction) document.view();
		long started = System.nanoTime();
		try {
			byte[] bytes;
			long state;
			synchronized (transaction.getViewMonitor()) {
				transaction.lockView();
				try {
					if (closed || transaction.isClosed() || document.isMerged()) {
						return;
					}
					state = states.incrementAndGet();
					CdoEdits edits = CdoEdits.of(transaction);
					if (edits.isEmpty() && sentBytes.isEmpty()) {
						bytes = null;
					} else {
						byte[] now = bytes(transaction, edits);
						if (sending) {
							sentBytes.add(now);
						}
						// The write that was due for the edits may come after the Save that sent them.
						boolean since = sentBytes.isEmpty()
								|| !Arrays.equals(now, sentBytes.get(sentBytes.size() - 1));
						bytes = file(transaction, now, since);
					}
				} finally {
					transaction.unlockView();
				}
			}
			synchronized (this) {
				if (!closed && state > written) {
					written = state;
					if (bytes != null) {
						store(bytes);
					} else if (place != null) {
						Files.deleteIfExists(place.edits());
					}
				}
			}
			failed = false;
		} catch (IOException | RuntimeException e) {
			if (!failed) {
				failed = true;
				LOG.log(Level.WARNING, "Can't keep the unsaved edits of " + document.getURI() + " in " + folder, e);
			}
		}
		lastDuration = System.nanoTime() - started;
	}

	private static byte[] bytes(InternalCDOTransaction transaction, CdoEdits edits) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		ExtendedDataOutputStream data = new ExtendedDataOutputStream(bytes);
		CDODataOutput out = CdoEdits.output(transaction, data);
		edits.write(out);
		data.flush();
		return bytes.toByteArray();
	}

	/** @param since whether {@code now} has edits that the last Save didn't send */
	private byte[] file(InternalCDOTransaction transaction, byte[] now, boolean since) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		ExtendedDataOutputStream out = new ExtendedDataOutputStream(bytes);
		new Header(document.getURI().toString(), branchOf(document), userOf(document), System.currentTimeMillis(), FORMAT)
				.write(out);
		out.writeUTF(transaction.getSession().getRepositoryInfo().getUUID());
		CdoEdits.output(transaction, out).writeCDOID(document.resourceID());
		out.writeBoolean(document.isUpgradeNeeded());
		out.writeBoolean(since);
		out.writeInt(sentBytes.size());
		for (byte[] each : sentBytes) {
			out.writeInt(each.length);
			out.write(each);
		}
		out.writeInt(now.length);
		out.write(now);
		out.flush();
		return bytes.toByteArray();
	}

	private synchronized void store(byte[] bytes) throws IOException {
		Path target = place().edits();
		Path temporary = target.resolveSibling(EDITS + ".tmp");
		try (FileChannel file = FileChannel.open(temporary, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
				StandardOpenOption.TRUNCATE_EXISTING)) {
			ByteBuffer buffer = ByteBuffer.wrap(bytes);
			while (buffer.hasRemaining()) {
				file.write(buffer);
			}
			file.force(true);
		}
		Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	private synchronized Place place() throws IOException {
		if (place == null) {
			if (!Files.isDirectory(folder)) {
				Files.createDirectories(folder.toAbsolutePath().getParent());
				createFolder(folder);
			}
			Path own = folder.resolve(UUID.randomUUID().toString());
			createFolder(own);
			place = Place.take(own);
			if (place == null) {
				throw new IOException("can't lock " + own);
			}
		}
		return place;
	}

	/** Creates a folder that only the user can read, where the file system knows such. */
	private static void createFolder(Path path) throws IOException {
		FileStore store = Files.getFileStore(path.toAbsolutePath().getParent());
		FileAttribute<?>[] attributes = store.supportsFileAttributeView(PosixFileAttributeView.class)
				? new FileAttribute<?>[] {
						PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")) }
				: new FileAttribute<?>[0];
		try {
			Files.createDirectory(path, attributes);
		} catch (java.nio.file.FileAlreadyExistsException e) {
			if (!Files.isDirectory(path)) {
				throw e;
			}
		}
	}

	/** @return the folder for attachment content that the repository doesn't have yet (SH-05) */
	synchronized Path attachments() throws IOException {
		Path attachments = place().folder().resolve(ATTACHMENTS);
		return Files.createDirectories(attachments);
	}

	/** The edits were committed or discarded. */
	void clear() {
		synchronized (this) {
			written = states.incrementAndGet();
			sentBytes.clear();
			if (place != null) {
				try {
					Files.deleteIfExists(place.edits());
				} catch (IOException e) {
					LOG.log(Level.WARNING, "Can't delete the recovery file " + place.edits(), e);
				}
			}
		}
		if (((InternalCDOTransaction) document.view()).isDirty()) {
			changed(); // edited meanwhile, in another thread
		}
	}

	/** The document is no longer open. Edits that are still in the file stay there, to be found by Open. */
	synchronized void close() {
		closed = true;
		if (place == null) {
			return;
		}
		if (Files.exists(place.edits())) {
			place.release();
		} else {
			place.delete();
		}
		place = null;
	}

	// --- Restoring ---

	/** @return the newest edits of this document that a program left, or {@code null} if there are none */
	Leftover find() {
		List<Path> folders;
		try (Stream<Path> all = Files.list(folder)) {
			folders = all.filter(Files::isDirectory).toList();
		} catch (IOException e) {
			return null; // none was ever made
		}
		Leftover newest = null;
		for (Path each : folders) {
			Path edits = each.resolve(EDITS);
			try {
				if (!Files.exists(edits)) {
					clearAway(each);
					continue;
				}
				if (!header(edits).isFor(document)) {
					continue;
				}
				Place taken = Place.take(each);
				if (taken == null) {
					continue;
				}
				if (!Files.exists(edits)) {
					taken.delete();
					continue;
				}
				Leftover found = new Leftover(taken, header(edits));
				if (newest == null || newest.header.time < found.header.time) {
					if (newest != null) {
						newest.place.release();
					}
					newest = found;
				} else {
					taken.release();
				}
			} catch (IOException | RuntimeException e) {
				if (Files.exists(edits)) {
					LOG.log(Level.WARNING, "Can't read the recovery file " + edits, e);
				}
			}
		}
		return newest;
	}

	private static Header header(Path edits) throws IOException {
		try (DataInputStream in = new DataInputStream(Files.newInputStream(edits))) {
			return Header.read(in);
		}
	}

	private static void clearAway(Path unused) throws IOException {
		if (Files.getLastModifiedTime(unused).toInstant().isBefore(Instant.now().minus(UNUSED))) {
			Place taken = Place.take(unused);
			if (taken != null) {
				taken.delete();
			}
		}
	}

	/** Leaves the edits where they are. */
	void leave(Leftover leftover) {
		leftover.place.release();
	}

	void discard(Leftover leftover) {
		leftover.place.delete();
	}

	/** What a file holds. */
	static final class Content {
		boolean upgraded;
		private CdoEdits now;
		/** The Save that the server took without the document hearing of it, or {@code null}. */
		private CdoSentCommit taken;
		private List<byte[]> sent = new ArrayList<>();
		/** Whether there are edits that the server doesn't have. */
		boolean unsaved = true;
	}

	/**
	 * @throws IOException if the edits can't be read, or are another document's that had the same address; the message
	 *                     says so to the user
	 */
	Content read(Leftover leftover) throws IOException {
		InternalCDOTransaction transaction = (InternalCDOTransaction) document.view();
		if (leftover.header.format != FORMAT) {
			throw new IOException("a newer version of the application wrote them");
		}
		byte[] all = Files.readAllBytes(leftover.place.edits());
		try (InputStream bytes = new ByteArrayInputStream(all);
				ExtendedDataInputStream in = new ExtendedDataInputStream(bytes)) {
			Header.read(in);
			String repository = in.readUTF();
			if (!repository.equals(transaction.getSession().getRepositoryInfo().getUUID())) {
				throw new IOException("the server has another repository of that name now");
			}
			CDOID resource = CdoEdits.input(transaction, in).readCDOID();
			if (!resource.equals(document.resourceID())) {
				throw new IOException("the document was replaced by another one");
			}
			Content content = new Content();
			content.upgraded = in.readBoolean();
			boolean since = in.readBoolean();
			for (int i = in.readInt(); i > 0; i--) {
				byte[] each = in.readNBytes(in.readInt());
				content.sent.add(each);
				CdoSentCommit commit = edits(transaction, each).toSentCommit(transaction);
				if (content.taken == null && document.isTaken(commit)) {
					content.taken = commit;
				}
			}
			content.now = edits(transaction, in.readNBytes(in.readInt()));
			content.unsaved = since || content.taken == null;
			return content;
		}
	}

	private static CdoEdits edits(InternalCDOTransaction transaction, byte[] bytes) throws IOException {
		CDODataInput in = CdoEdits.input(transaction, new ExtendedDataInputStream(new ByteArrayInputStream(bytes)));
		return CdoEdits.read(in);
	}

	/** @return the attachment content that came with the restored edits, or {@code null} if there is none */
	synchronized Path restoredAttachments() {
		Path files = place.folder().resolve(ATTACHMENTS);
		return Files.isDirectory(files) ? files : null;
	}

	/** Puts the edits back into the document, whose file this now is. */
	void restore(Leftover leftover, Content content) {
		InternalCDOTransaction transaction = (InternalCDOTransaction) document.view();
		synchronized (transaction.getViewMonitor()) {
			transaction.lockView();
			try {
				Set<CDOID> settled = Set.of();
				if (content.taken != null) {
					document.keepSent(content.taken);
					settled = content.taken.elements();
				}
				content.now.restore(transaction, settled);
				sentBytes.addAll(content.sent);
			} finally {
				transaction.unlockView();
			}
		}
		synchronized (this) {
			place = leftover.place;
		}
	}
}
