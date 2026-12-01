package io.github.wojtacho.obsidian.account;

/** Why the Microsoft session could not be refreshed when the game was started; "" when all is well. */
public final class AccountProblem {
	private static String text = System.getProperty("obsidian.accountError", "");

	private AccountProblem() {}

	public static String text() {
		return text;
	}

	/** Signing in again helps; otherwise (no connection) trying again later does. */
	public static boolean signIn() {
		return Boolean.getBoolean("obsidian.accountSignIn");
	}

	static void solved() {
		text = "";
	}

	public static void changed(String problem) {
		text = problem;
	}
}
