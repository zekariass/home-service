/**
 * <b>Training</b> module.
 * <p>
 * The training academy (Design §7.4, §15.2; contract {@code training.yaml}): the module library
 * with its drafts and immutable published versions, the provider app's modules, offline packages,
 * lesson views and server-graded quiz attempts, and module completions.
 * <p>
 * Published: {@link com.homeservice.api.training.TrainingLibraryService} and
 * {@link com.homeservice.api.training.TrainingSettingsService} (Admin),
 * {@link com.homeservice.api.training.MyTrainingService} (provider app),
 * {@link com.homeservice.api.training.TrainingCompletions} (other modules), their views and
 * exceptions, the transition tables, and the event
 * {@link com.homeservice.api.training.TrainingModuleCompleted}. Answer keys never appear in a view
 * the provider app receives.
 * <p>
 * Other modules use only the types in this package. Everything in sub-packages is internal, and
 * the boundary test ({@code ModularityTests}) fails the build when another module uses it.
 */
@ApplicationModule(displayName = "Training")
@NullMarked
package com.homeservice.api.training;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
