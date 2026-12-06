package com.humanfactor.bindery.core;

import org.eclipse.emf.common.notify.AdapterFactory;

/**
 * Supplies the {@link AdapterFactory} a document's editing domain uses (SPI-06). Pass one with the
 * {@link EDocument#OPTION_ADAPTER_FACTORY_PROVIDER} option.
 */
@FunctionalInterface
public interface AdapterFactoryProvider {

	AdapterFactory getAdapterFactory();
}
