/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests.contract;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.opentest4j.TestAbortedException;

/**
 * Reports a test an engine is known to fail as skipped, with the reason, and fails it once the engine passes, so the
 * list of {@link SynchronizationContract#knownGaps() known gaps} can't outlive the gaps.
 */
final class KnownGaps implements InvocationInterceptor {

	/** Marks a test an engine with the gap can pass by luck, so passing it once doesn't show the gap is closed. */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.METHOD)
	@interface TimingDependent {
	}

	@Override
	public void interceptTestMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> method,
			ExtensionContext context) throws Throwable {
		String name = method.getExecutable().getName();
		String gap = ((SynchronizationContract) context.getRequiredTestInstance()).knownGaps().get(name);
		if (gap == null) {
			invocation.proceed();
			return;
		}
		try {
			invocation.proceed();
		} catch (TestAbortedException e) {
			throw e;
		} catch (Exception | AssertionError e) {
			throw new TestAbortedException("Known gap: " + gap, e);
		}
		if (method.getExecutable().isAnnotationPresent(TimingDependent.class)) {
			throw new TestAbortedException("Known gap, though the test passed this time: " + gap);
		}
		throw new AssertionError("This engine now meets the contract: remove " + name + " from its known gaps");
	}
}
