package com.norte.crm.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.norte.crm.domain.Activity;
import com.norte.crm.domain.ActivityRepository;
import com.norte.crm.domain.OpportunityRepository;
import com.norte.parties.Companies;
import com.norte.shared.application.jobs.TenantJobHandler;
import com.norte.shared.application.mail.Mail;
import com.norte.shared.application.mail.Mailer;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.users.TenantUsers;
import com.norte.shared.domain.Email;
import com.norte.shared.domain.settings.CompanySettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Envía el recordatorio de una actividad (paso 2.7) con la plantilla {@code activity-reminder}, en el idioma y la zona
 * horaria de la empresa. No lo envía si la actividad ya no existe, está hecha, ya se avisó o ahora tiene otra hora de
 * aviso (el trabajo de esa hora ya está programado). Si el correo falla, JobRunr lo reintenta.
 */
@Component
public class ActivityReminderHandler extends TenantJobHandler<ActivityReminder> {

	private static final Logger log = LoggerFactory.getLogger(ActivityReminderHandler.class);

	private final ActivityRepository activities;

	private final OpportunityRepository opportunities;

	private final Companies companies;

	private final TenantUsers users;

	private final CompanySettingsService settings;

	private final Mailer mailer;

	private final MessageSource messages;

	private final TransactionTemplate transactions;

	private final Clock clock;

	ActivityReminderHandler(ActivityRepository activities, OpportunityRepository opportunities, Companies companies,
			TenantUsers users, CompanySettingsService settings, Mailer mailer, MessageSource messages,
			TransactionTemplate transactions, Clock clock) {
		this.activities = activities;
		this.opportunities = opportunities;
		this.companies = companies;
		this.users = users;
		this.settings = settings;
		this.mailer = mailer;
		this.messages = messages;
		this.transactions = transactions;
		this.clock = clock;
	}

	@Override
	protected void handle(ActivityReminder request) {
		Instant at = Instant.parse(request.remindAt());
		transactions.executeWithoutResult(status -> {
			Optional<Activity> found = activities.findById(request.activityId());
			if (found.isEmpty() || !found.get().isReminderDue(at)) {
				log.info("Reminder for activity {} skipped: it changed or no longer exists", request.activityId());
				return;
			}
			Activity activity = found.get();
			Optional<String> to = users.find(activity.ownerId()).map(TenantUsers.TenantUser::email);
			if (to.isEmpty() || to.get() == null || !Email.isValid(to.get())) {
				log.warn("Reminder for activity {} not sent: its owner has no valid email", activity.id());
			}
			else {
				mailer.send(mail(activity, to.get()));
			}
			activity.reminderSent(clock.instant());
			activities.saveAndFlush(activity);
		});
	}

	private Mail mail(Activity activity, String to) {
		CompanySettings.Details company = settings.current().details();
		Locale locale = Locale.forLanguageTag(company.language());
		ZoneId zone = ZoneId.of(company.timeZone());
		var variables = new HashMap<String, Object>();
		variables.put("ownerName", users.find(activity.ownerId()).map(TenantUsers.TenantUser::name).orElse(""));
		variables.put("subject", activity.subject());
		variables.put("kind",
				messages.getMessage("mail.activity.kind." + activity.kind().code(), null, locale));
		variables.put("when", DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG, FormatStyle.SHORT)
			.withLocale(locale)
			.withZone(zone)
			.format(activity.dueAt()));
		activity.companyId()
			.map(id -> companies.names(List.of(id)).get(id))
			.ifPresent(name -> variables.put("companyName", name));
		activity.opportunityId()
			.flatMap(opportunities::findById)
			.ifPresent(opportunity -> variables.put("opportunityTitle", opportunity.title()));
		activity.notes().ifPresent(notes -> variables.put("notes", notes));
		String sender = Optional.ofNullable(company.tradeName()).orElse(company.legalName());
		variables.put("senderName", sender);
		return new Mail(Email.of(to), "activity-reminder", locale, variables, sender, Optional.empty(), List.of());
	}

}
