package com.deluxified.jukebox;

/** The arcade-game visuals, by the name the service's visual carries. */
final class Games {
    static final String[] IDS = {"breakout", "defender", "pacman", "pong", "tempest", "missiles", "asteroids", "mario"};
    static final String[] NAMES = {"🧱 Breakout", "🛸 Defender", "🟡 Pac-Man", "🏓 Pong", "🌀 Tempest", "💥 Missile Command", "☄️ Asteroids", "🍄 Mario"};

    static boolean is(String visual) { return java.util.Arrays.asList(IDS).contains(visual); }

    static Game make(String visual) {
        switch (visual) {
            case "breakout": return new Breakout();
            case "defender": return new Defender();
            case "pacman": return new PacMan();
            case "pong": return new Pong();
            case "tempest": return new Tempest();
            case "asteroids": return new Asteroids();
            case "mario": return new Plumber();
            default: return new Missiles();
        }
    }
}
