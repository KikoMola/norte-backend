package com.norte.treasury.application;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.norte.shared.domain.Money;
import com.norte.treasury.domain.DueItem;

/** Cuánto se parece un vencimiento a un movimiento del banco (paso 4.5). Cero es «nada que ver». */
final class MatchScore {

	private static final Pattern SEPARATORS = Pattern.compile("[^a-z0-9]+");

	/** Palabras que lleva cualquier empresa: no dicen de cuál se trata. */
	private static final Set<String> GENERIC = Set.of("the", "del", "los", "las", "sociedad", "limitada", "anonima",
			"empresa", "grupo", "servicios", "soluciones", "distribuciones", "comercial", "hijos");

	private MatchScore() {
	}

	static int of(String concept, Money amount, DueItem item) {
		return of(concept, amount, item.documentNumber(), item.partyName(), item.outstanding());
	}

	static int of(String concept, Money amount, String number, String partyName, Money outstanding) {
		String text = plain(concept);
		boolean sameAmount = outstanding.compareTo(amount) == 0;
		int score = sameAmount ? 4 : 0;
		String compactNumber = plain(number).replace(" ", "");
		// Un número muy corto («7») sale en cualquier concepto.
		if (compactNumber.length() >= 4 && text.replace(" ", "").contains(compactNumber)) {
			score += 5;
		}
		if (Stream.of(plain(partyName).split(" "))
			.filter(word -> word.length() >= 3 && !GENERIC.contains(word))
			.anyMatch(word -> (" " + text + " ").contains(" " + word + " "))) {
			score += 3;
		}
		// Un importe menor puede ser un pago parcial; uno mayor no puede ser solo de este vencimiento.
		return !sameAmount && amount.isGreaterThan(outstanding) && score < 5 ? 0 : score;
	}

	/** Sin tildes, en minúsculas y con las palabras separadas por un espacio. */
	private static String plain(String text) {
		String ascii = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
		return SEPARATORS.matcher(ascii).replaceAll(" ").strip();
	}

}
