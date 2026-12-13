package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.cli.Cli;

/** Command line entry point. */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        int code = new Cli().run(args);
        if (code != 0) {
            System.exit(code);
        }
    }
}
