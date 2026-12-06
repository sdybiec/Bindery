package com.humanfactor.bindery.engine.xmi;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.command.BasicCommandStack;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.PackageNotFoundException;
import org.eclipse.emf.ecore.xmi.XMIException;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.IDisposable;

import com.humanfactor.bindery.core.AdapterFactoryProvider;
import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.core.EDocumentWarningHandler;

/**
 * A document stored by the {@link XmiDocumentEngine}: a root XMI resource (SPI-04) and any resources
 * it references, loaded into one editing domain (SPI-06).
 */
final class XmiDocument implements EDocument {

	private static final Map<String, Object> SAVE_OPTIONS = Map.of(
			Resource.OPTION_SAVE_ONLY_IF_CHANGED, Resource.OPTION_SAVE_ONLY_IF_CHANGED_MEMORY_BUFFER,
			Resource.OPTION_LINE_DELIMITER, Resource.OPTION_LINE_DELIMITER_UNSPECIFIED);

	private final XmiDocumentEngine engine;
	/** The options New or Open was given; Open asks their warning handler about EDOC-303. */
	private final Map<String, ?> options;
	private final AdapterFactory adapterFactory;
	private final boolean ownsAdapterFactory;
	private final AdapterFactoryEditingDomain editingDomain;
	/** When each file was last read or written by this document, to detect changes on disk (EDOC-403). */
	private final Map<URI, Long> timeStamps = new HashMap<>();
	private URI uri;
	private Resource rootResource;
	private boolean open;

	XmiDocument(XmiDocumentEngine engine, URI uri, Map<String, ?> options) {
		this.engine = engine;
		this.uri = uri;
		this.options = options == null ? Map.of() : options;
		Object provider = options == null ? null : options.get(OPTION_ADAPTER_FACTORY_PROVIDER);
		if (provider instanceof AdapterFactoryProvider p) {
			this.adapterFactory = p.getAdapterFactory();
			this.ownsAdapterFactory = false;
		} else {
			this.adapterFactory = new ComposedAdapterFactory(ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
			this.ownsAdapterFactory = true;
		}
		this.editingDomain = new AdapterFactoryEditingDomain(adapterFactory, new BasicCommandStack());
	}

	// --- New and Open (called by the engine) ---

	void create(EObject root, Monitor monitor) throws EDocumentException {
		rootResource = newResource(uri);
		rootResource.getContents().add(root);
		open = true;
		try {
			saveResources(monitor);
		} catch (EDocumentException e) {
			unload();
			throw e;
		}
	}

	void load(Monitor monitor) throws EDocumentException {
		if (!engine.exists(uri)) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
		monitor.beginTask("Opening " + getDisplayName(), 1);
		try {
			rootResource = newResource(uri);
			rootResource.load(null);
		} catch (IOException | RuntimeException e) {
			EDocumentException failure = loadFailure(e);
			unload();
			throw failure;
		} finally {
			monitor.done();
		}
		if (rootResource.getContents().isEmpty()) {
			unload();
			throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
		}
		int unresolved = resolveReferences();
		if (unresolved > 0) {
			try {
				EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.UNRESOLVED_REFERENCES, uri)
						.value("count", unresolved).build());
			} catch (EDocumentException cancelled) {
				unload();
				throw cancelled;
			}
		}
		for (Resource resource : editingDomain.getResourceSet().getResources()) {
			if (resource.getErrors().isEmpty()) {
				recordTimeStamp(resource);
			}
		}
		open = true;
	}

	/**
	 * Loads every resource the document references and counts the references that still point nowhere
	 * (EDOC-303), such as those into a file that was moved or deleted.
	 */
	private int resolveReferences() {
		ResourceSet resourceSet = editingDomain.getResourceSet();
		EcoreUtil.resolveAll(resourceSet);
		int count = 0;
		for (Collection<EStructuralFeature.Setting> settings : EcoreUtil.UnresolvedProxyCrossReferencer
				.find(resourceSet).values()) {
			count += settings.size();
		}
		return count;
	}

	// --- EDocument ---

	@Override
	public URI getURI() {
		return uri;
	}

	@Override
	public XmiDocumentEngine getEngine() {
		return engine;
	}

	/** SPI-08: the nsURI, with its version, of the root element's EPackage. */
	@Override
	public String getContentType() {
		return getRoot().eClass().getEPackage().getNsURI();
	}

	@Override
	public Resource getRootResource() {
		checkOpen();
		return rootResource;
	}

	@Override
	public EObject getRoot() {
		return getRootResource().getContents().get(0);
	}

	@Override
	public AdapterFactoryEditingDomain getEditingDomain() {
		checkOpen();
		return editingDomain;
	}

	@Override
	public boolean isOpen() {
		return open;
	}

	@Override
	public boolean isSaveNeeded() {
		return open && ((BasicCommandStack) editingDomain.getCommandStack()).isSaveNeeded();
	}

	/**
	 * Save (SPI-03): writes every changed resource of the document. If a file changed on disk after it
	 * was read, the warning handler is asked whether to overwrite it (EDOC-403).
	 *
	 * @throws EDocumentException EDOC-403 if overwriting was cancelled, in which case nothing is written;
	 *                            EDOC-402 if a file is read-only; EDOC-401 otherwise
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (changedOnDisk()) {
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.CHANGED_ELSEWHERE, uri).build());
		}
		saveResources(monitor);
	}

	/**
	 * Save As... (SPI-03): writes the document to {@code newUri} on this engine and takes that URI. The
	 * file at the old URI is left as it was. If a document already exists at {@code newUri}, the warning
	 * handler is asked whether to replace it (EDOC-103).
	 *
	 * @throws EDocumentException EDOC-102 if {@code newUri} is not an XMI address (use Save On... for
	 *                            another engine); EDOC-103 if replacing was cancelled
	 */
	@Override
	public void saveAs(URI newUri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		engine.checkAddress(newUri);
		if (engine.exists(newUri)) {
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.ALREADY_EXISTS, newUri).build());
		}
		URI oldUri = uri;
		Long oldTimeStamp = timeStamps.remove(oldUri);
		rootResource.setURI(newUri);
		uri = newUri;
		try {
			saveResources(monitor);
		} catch (EDocumentException e) {
			rootResource.setURI(oldUri);
			uri = oldUri;
			if (oldTimeStamp != null) {
				timeStamps.put(oldUri, oldTimeStamp);
			}
			throw e;
		}
		engine.moved(oldUri, newUri, this);
	}

	/** Save On... (SPI-09): see {@link com.humanfactor.bindery.core.EDocumentEngines#saveOn}. */
	@Override
	public EDocument saveOn(URI target, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		return engine.getEngines().saveOn(this, target, options, monitor);
	}

	/**
	 * Close (SPI-03), as 02-engines.md, Closing with unsaved changes, proposes for the filesystem
	 * engine: SAVE writes every changed resource, then unloads; DISCARD unloads and leaves the files as
	 * they are. If saving fails or a warning is cancelled, the document stays open with its changes.
	 */
	@Override
	public void close(UnsavedChanges unsavedChanges, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (!open) {
			return;
		}
		if (unsavedChanges == UnsavedChanges.SAVE && isSaveNeeded()) {
			save(options, monitor);
		}
		unload();
		engine.closed(uri, this);
	}

	// --- Resources ---

	private Resource newResource(URI resourceUri) {
		ResourceSet resourceSet = editingDomain.getResourceSet();
		Resource resource = resourceSet.createResource(resourceUri);
		if (resource == null) {
			// No factory registered for the extension or content type: FS-01, plain XMI.
			resource = new XMIResourceFactoryImpl().createResource(resourceUri);
			resourceSet.getResources().add(resource);
		}
		return resource;
	}

	private List<Resource> savableResources() {
		List<Resource> resources = new ArrayList<>();
		for (Resource resource : editingDomain.getResourceSet().getResources()) {
			// A resource that failed to load, such as the target of an unresolved reference, is never
			// written: saving it would replace the file with an empty one.
			if (resource.isLoaded() && resource.getErrors().isEmpty() && !editingDomain.isReadOnly(resource)
					&& engine.canHandle(resource.getURI())) {
				resources.add(resource);
			}
		}
		return resources;
	}

	private void saveResources(Monitor progress) throws EDocumentException {
		Monitor monitor = progress != null ? progress : new BasicMonitor();
		List<Resource> resources = savableResources();
		for (Resource resource : resources) {
			if (isReadOnlyOnDisk(resource.getURI())) {
				throw engine.diagnostic(EDocumentError.READ_ONLY, uri).toException();
			}
		}
		monitor.beginTask("Saving " + getDisplayName(), resources.size());
		try {
			for (Resource resource : resources) {
				try {
					resource.save(SAVE_OPTIONS);
				} catch (IOException | RuntimeException e) {
					throw saveFailure(e);
				}
				recordTimeStamp(resource);
				monitor.worked(1);
			}
		} finally {
			monitor.done();
		}
		((BasicCommandStack) editingDomain.getCommandStack()).saveIsDone();
	}

	private boolean changedOnDisk() {
		for (Map.Entry<URI, Long> entry : timeStamps.entrySet()) {
			Long now = timeStamp(entry.getKey());
			if (now != null && !now.equals(entry.getValue())) {
				return true;
			}
		}
		return false;
	}

	private void recordTimeStamp(Resource resource) {
		Long timeStamp = timeStamp(resource.getURI());
		if (timeStamp != null) {
			timeStamps.put(resource.getURI(), timeStamp);
		}
	}

	private Long timeStamp(URI resourceUri) {
		Object value = attributes(resourceUri).get(URIConverter.ATTRIBUTE_TIME_STAMP);
		return value instanceof Long l && l != URIConverter.NULL_TIME_STAMP ? l : null;
	}

	private boolean isReadOnlyOnDisk(URI resourceUri) {
		return Boolean.TRUE.equals(attributes(resourceUri).get(URIConverter.ATTRIBUTE_READ_ONLY));
	}

	private Map<String, ?> attributes(URI resourceUri) {
		URIConverter converter = editingDomain.getResourceSet().getURIConverter();
		if (!converter.exists(resourceUri, null)) {
			return Map.of();
		}
		return converter.getAttributes(resourceUri, Map.of(URIConverter.OPTION_REQUESTED_ATTRIBUTES,
				Set.of(URIConverter.ATTRIBUTE_TIME_STAMP, URIConverter.ATTRIBUTE_READ_ONLY)));
	}

	private void unload() {
		for (Resource resource : List.copyOf(editingDomain.getResourceSet().getResources())) {
			resource.unload();
		}
		editingDomain.getResourceSet().getResources().clear();
		editingDomain.getCommandStack().flush();
		if (ownsAdapterFactory && adapterFactory instanceof IDisposable disposable) {
			disposable.dispose();
		}
		timeStamps.clear();
		open = false;
	}

	private void checkOpen() {
		if (!open) {
			throw new IllegalStateException(uri + " is not open");
		}
	}

	// --- Error mapping (SPI-07) ---

	private EDocumentException loadFailure(Exception e) {
		PackageNotFoundException unknownPackage = find(e, PackageNotFoundException.class);
		if (unknownPackage == null) {
			for (Resource.Diagnostic error : rootResource.getErrors()) {
				if (error instanceof PackageNotFoundException p) {
					unknownPackage = p;
				}
			}
		}
		if (unknownPackage != null) {
			return engine.diagnostic(EDocumentError.UNKNOWN_CONTENT_TYPE, uri).value("nsUri", unknownPackage.uri())
					.cause(e).toException();
		}
		if (find(e, FileNotFoundException.class) != null || find(e, NoSuchFileException.class) != null) {
			return engine.diagnostic(EDocumentError.NOT_FOUND, uri).cause(e).toException();
		}
		if (find(e, AccessDeniedException.class) != null) {
			return engine.diagnostic(EDocumentError.ACCESS_DENIED, uri).value("permission", "read").cause(e)
					.toException();
		}
		XMIException parseError = find(e, XMIException.class);
		String detail = parseError != null && parseError.getLine() > 0
				? "the content at line " + parseError.getLine() + " is not valid XMI"
				: "the file is not valid XMI";
		return engine.diagnostic(EDocumentError.UNREADABLE, uri).value("detail", detail).cause(e).toException();
	}

	private EDocumentException saveFailure(Exception e) {
		if (find(e, AccessDeniedException.class) != null) {
			return engine.diagnostic(EDocumentError.READ_ONLY, uri).cause(e).toException();
		}
		String detail;
		if (find(e, FileNotFoundException.class) != null || find(e, NoSuchFileException.class) != null) {
			detail = "its folder does not exist";
		} else if (String.valueOf(e.getMessage()).contains("No space left")) {
			detail = "the disk is full";
		} else {
			detail = "the file could not be written";
		}
		return engine.diagnostic(EDocumentError.SAVE_FAILED, uri).value("detail", detail).cause(e).toException();
	}

	/** @return the first throwable of {@code type} in {@code e}'s cause chain, or {@code null} */
	private static <T extends Throwable> T find(Throwable e, Class<T> type) {
		for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
			if (type.isInstance(t)) {
				return type.cast(t);
			}
		}
		return null;
	}
}
