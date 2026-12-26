package io.github.zvulpi.glasschutz.rechte;

// Bewusst eng: genau zwei Fähigkeiten, keine beliebigen Befehle.
interface IShell {
    void destroy() = 16777114;
    String nutzung(String op) = 1;
    String entziehe(String paket, String recht, int nutzer) = 2;
}
