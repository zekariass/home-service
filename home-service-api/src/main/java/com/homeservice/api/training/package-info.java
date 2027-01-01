/**
 * <b>Training</b> module.
 * <p>
 * The training academy (Design §7.4, §15.2; contract {@code training.yaml}): the module library
 * with its drafts and immutable published versions, the provider app's modules, offline packages,
 * lesson views and server-graded quiz attempts, trainers' practical sign-offs, module completions,
 * certification paths, and the certification awards that set a provider's level for a skill
 * through the provider module.
 * <p>
 * Published: {@link com.homeservice.api.training.TrainingLibraryService} and
 * {@link com.homeservice.api.training.TrainingSettingsService},
 * {@link com.homeservice.api.training.CertificationPathService} and
 * {@link com.homeservice.api.training.CertificationAwardService},
 * {@link com.homeservice.api.training.TrainingSignOffService} and
 * {@link com.homeservice.api.training.TrainingRecordService} (Admin),
 * {@link com.homeservice.api.training.MyTrainingService} and
 * {@link com.homeservice.api.training.MyCertificationService} (provider app),
 * {@link com.homeservice.api.training.TrainingCompletions} (other modules), their views and
 * exceptions, the transition tables (certification path changes are maker-checker, Q1), and the
 * events
 * {@link com.homeservice.api.training.TrainingModuleCompleted},
 * {@link com.homeservice.api.training.CertificationAwarded},
 * {@link com.homeservice.api.training.CertificationAwardEnded},
 * {@link com.homeservice.api.training.TrainingCompletionWithdrawn} and
 * {@link com.homeservice.api.training.CertificationPathChanged}. Answer keys never appear in a view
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
