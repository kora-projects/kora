package io.koraframework.http.client.common.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Allows a response mapper to transfer ownership of the response to a stream inside its result. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface StreamingResponse {}
