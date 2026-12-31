package com.homeservice.api.promotions.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.http.HttpStatus;

/**
 * The other success statuses a handler answers with, besides its {@code @ResponseStatus}, with the
 * same body: for example 200 for a repeated acceptance that 201 answers the first time. The handler
 * returns a {@code ResponseEntity} with the status it chose. Documentation only: the API contract
 * check reads it (springdoc is a test dependency, so its own annotations are not available here).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface AlsoAnswers {

	HttpStatus[] value();

}
