import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * SigEvento - Plataforma de gerenciamento de eventos (versão console, em memória).
 * Compilar: javac SigEvento.java   |   Executar: java SigEvento
 * Login inicial do gerente: gerente@sigevento.com / admin123
 */
public class SigEvento {

    // ===================== Enums =====================
    enum Perfil { GERENTE, ORGANIZADOR, PARTICIPANTE }
    enum TipoEvento { PUBLICO, PRIVADO }
    enum TipoSolicitacao { EXCLUIR_EVENTO, EXCLUIR_SALA, EXCLUIR_PATROCINADOR }
    enum StatusSolicitacao { PENDENTE, APROVADA, REJEITADA }

    static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    static final DateTimeFormatter FMT_DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    static int proximoId = 1;
    static int novoId() { return proximoId++; }

    // ===================== Entidades =====================
    static class Usuario {
        final int id = novoId();
        String cpf, nome, email, senha, infoCracha = "";
        LocalDate nascimento;
        Perfil perfil;
        final List<String> notificacoes = new ArrayList<>();

        @Override public String toString() {
            return String.format("#%d | %s | CPF %s | %s | %s | nasc. %s", id, nome, cpf, email, perfil,
                    nascimento.format(FMT_DATA));
        }
    }

    static class Local {
        final int id = novoId();
        String nome, endereco;
        @Override public String toString() { return nome + " (" + endereco + ")"; }
    }

    static class Patrocinador {
        final int id = novoId();
        String nome, email, descricao;
        @Override public String toString() { return "#" + id + " " + nome + " - " + email; }
    }

    static class Questao {
        final int id = novoId();
        String texto;
        @Override public String toString() { return "#" + id + " " + texto; }
    }

    static class Sala {
        final int id = novoId();
        String nome, palestrante;
        LocalDateTime inicio, fim;
        int max, min;
        final List<String> artigos = new ArrayList<>();
        final Set<Integer> inscritos = new LinkedHashSet<>();
        final Set<Integer> presentes = new HashSet<>();
        @Override public String toString() {
            return String.format("#%d %s | %s a %s | palestrante: %s | vagas %d/%d", id, nome,
                    inicio.format(FMT), fim.format(FMT), palestrante, inscritos.size(), max);
        }
    }

    record Contestacao(int usuarioId, String alvo, String texto, String imagem, int salaId) { }

    static class Evento {
        final int id = novoId();
        String nome, nomeFormulario = "Formulário de avaliação";
        LocalDateTime inicio, fim;
        int max, min, horas;
        TipoEvento tipo;
        Local local;
        Usuario organizador;
        int salasParaPresencaAutomatica = 0; // 0 = desligado
        final Map<Integer, Boolean> inscritos = new LinkedHashMap<>(); // idUsuario -> presença
        final Set<String> convidados = new HashSet<>();
        final List<Sala> salas = new ArrayList<>();
        final List<Patrocinador> patrocinadores = new ArrayList<>();
        final List<Questao> questoes = new ArrayList<>();
        final Map<Integer, Map<Integer, String>> respostas = new HashMap<>();
        final List<Contestacao> contestacoes = new ArrayList<>();

        @Override public String toString() {
            return String.format("#%d %s [%s] | %s a %s | %s | vagas %d/%d | %dh", id, nome, tipo,
                    inicio.format(FMT), fim.format(FMT), local, inscritos.size(), max, horas);
        }
    }

    static class Comentario {
        final int id = novoId();
        Usuario autor;
        String texto;
        boolean denunciado;
        @Override public String toString() {
            return "#" + id + " " + autor.nome + ": " + texto + (denunciado ? "  [DENUNCIADO]" : "");
        }
    }

    static class Solicitacao {
        final int id = novoId();
        TipoSolicitacao tipo;
        int eventoId, alvoId;
        Usuario solicitante;
        StatusSolicitacao status = StatusSolicitacao.PENDENTE;
        @Override public String toString() {
            return String.format("#%d %s | evento #%d | alvo #%d | por %s | %s", id, tipo, eventoId, alvoId,
                    solicitante.nome, status);
        }
    }

    // ===================== Regras de negócio =====================
    static class Plataforma {
        final List<Usuario> usuarios = new ArrayList<>();
        final List<Evento> eventos = new ArrayList<>();
        final List<Local> locais = new ArrayList<>();
        final List<Comentario> comentarios = new ArrayList<>();
        final List<Solicitacao> solicitacoes = new ArrayList<>();

        Plataforma() {
            cadastrarUsuario("00000000000", "Gerente", "gerente@sigevento.com", "admin123",
                    LocalDate.of(1990, 1, 1), Perfil.GERENTE);
        }

        static boolean gestor(Usuario u) { return u.perfil == Perfil.GERENTE || u.perfil == Perfil.ORGANIZADOR; }

        // ---- Usuários (RF001-RF005) ----
        Usuario cadastrarUsuario(String cpf, String nome, String email, String senha, LocalDate nasc, Perfil perfil) {
            if (!cpf.matches("\\d{11}")) throw new IllegalArgumentException("CPF deve ter 11 dígitos.");
            if (nome.isBlank()) throw new IllegalArgumentException("Nome obrigatório.");
            if (!email.contains("@")) throw new IllegalArgumentException("E-mail inválido.");
            if (senha.length() < 6) throw new IllegalArgumentException("Senha deve ter ao menos 6 caracteres.");
            for (Usuario u : usuarios) {
                if (u.cpf.equals(cpf)) throw new IllegalArgumentException("CPF já cadastrado.");
                if (u.email.equalsIgnoreCase(email)) throw new IllegalArgumentException("E-mail já cadastrado.");
            }
            Usuario u = new Usuario();
            u.cpf = cpf; u.nome = nome; u.email = email; u.senha = senha; u.nascimento = nasc; u.perfil = perfil;
            usuarios.add(u);
            return u;
        }

        Optional<Usuario> autenticar(String email, String senha) {
            return usuarios.stream().filter(u -> u.email.equalsIgnoreCase(email) && u.senha.equals(senha)).findFirst();
        }

        Usuario usuario(int id) {
            return usuarios.stream().filter(u -> u.id == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Usuário não encontrado."));
        }

        /** RF002: busca por nome, CPF, e-mail ou idade. Organizador só enxerga participantes dos seus eventos (RF003.2). */
        List<Usuario> buscarUsuarios(Usuario quem, String termo) {
            String t = termo.toLowerCase();
            return usuarios.stream().filter(u ->
                    u.nome.toLowerCase().contains(t) || u.cpf.contains(t) || u.email.toLowerCase().contains(t)
                            || String.valueOf(idade(u)).equals(t))
                    .filter(u -> quem.perfil == Perfil.GERENTE || participaDeEventoDe(quem, u))
                    .collect(Collectors.toList());
        }

        boolean participaDeEventoDe(Usuario org, Usuario alvo) {
            return eventos.stream().anyMatch(e -> e.organizador == org && e.inscritos.containsKey(alvo.id));
        }

        static int idade(Usuario u) { return java.time.Period.between(u.nascimento, LocalDate.now()).getYears(); }

        void excluirUsuario(Usuario executor, Usuario alvo) {
            if (executor != alvo && executor.perfil != Perfil.GERENTE)
                throw new SecurityException("Apenas o gerente pode excluir contas de outros usuários.");
            if (alvo.perfil == Perfil.GERENTE && usuarios.stream().filter(u -> u.perfil == Perfil.GERENTE).count() == 1)
                throw new IllegalStateException("Não é possível excluir o único gerente da plataforma.");
            for (Evento e : eventos) {
                e.inscritos.remove(alvo.id);
                for (Sala s : e.salas) { s.inscritos.remove(alvo.id); s.presentes.remove(alvo.id); }
            }
            comentarios.removeIf(c -> c.autor == alvo);
            usuarios.remove(alvo);
        }

        // ---- Locais (RF036-RF037) ----
        Local inserirLocal(String nome, String endereco) {
            Local l = new Local(); l.nome = nome; l.endereco = endereco; locais.add(l); return l;
        }

        Local local(int id) {
            return locais.stream().filter(l -> l.id == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Local não encontrado."));
        }

        // ---- Eventos (RF011-RF016, RF029) ----
        Evento evento(int id) {
            return eventos.stream().filter(e -> e.id == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Evento não encontrado."));
        }

        void exigirGestorDoEvento(Usuario u, Evento e) {
            if (u.perfil != Perfil.GERENTE && e.organizador != u)
                throw new SecurityException("Você não é o organizador deste evento.");
        }

        Evento criarEvento(Usuario org, String nome, LocalDateTime ini, LocalDateTime fim, int max, int min,
                           int horas, TipoEvento tipo, Local local) {
            if (!gestor(org)) throw new SecurityException("Apenas organizadores e gerentes criam eventos.");
            validarPeriodoEVagas(ini, fim, max, min);
            Evento e = new Evento();
            e.nome = nome; e.inicio = ini; e.fim = fim; e.max = max; e.min = min; e.horas = horas;
            e.tipo = tipo; e.local = local; e.organizador = org;
            eventos.add(e);
            return e;
        }

        void validarPeriodoEVagas(LocalDateTime ini, LocalDateTime fim, int max, int min) {
            if (!fim.isAfter(ini)) throw new IllegalArgumentException("A data de fim deve ser posterior ao início.");
            if (max <= 0 || min < 0 || min > max) throw new IllegalArgumentException("Quantidades de vagas inválidas.");
        }

        List<Evento> eventosVisiveis(Usuario u) {
            return eventos.stream().filter(e -> e.tipo == TipoEvento.PUBLICO || u.perfil == Perfil.GERENTE
                    || e.organizador == u || e.convidados.contains(u.email.toLowerCase()))
                    .sorted(Comparator.comparing(e -> e.inicio)).collect(Collectors.toList());
        }

        Evento eventoVisivel(Usuario u, int id) {
            Evento e = evento(id);
            if (!eventosVisiveis(u).contains(e)) throw new SecurityException("Evento privado: acesso apenas por convite.");
            return e;
        }

        void convidar(Usuario quem, Evento e, String email) {
            exigirGestorDoEvento(quem, e);
            if (e.tipo != TipoEvento.PRIVADO) throw new IllegalStateException("Convites são para eventos privados.");
            e.convidados.add(email.toLowerCase());
            System.out.println("[E-mail simulado] Convite enviado para " + email + " - evento \"" + e.nome + "\"");
        }

        void solicitarExclusao(Usuario quem, TipoSolicitacao tipo, Evento e, int alvoId) {
            exigirGestorDoEvento(quem, e);
            Solicitacao s = new Solicitacao();
            s.tipo = tipo; s.eventoId = e.id; s.alvoId = alvoId; s.solicitante = quem;
            solicitacoes.add(s);
            if (quem.perfil == Perfil.GERENTE) decidir(quem, s, true); // gerente aprova a si mesmo
        }

        /** RF013, RF019, RF027: gerente aprova/rejeita e a exclusão é comunicada aos inscritos. */
        void decidir(Usuario gerente, Solicitacao s, boolean aprovar) {
            if (gerente.perfil != Perfil.GERENTE) throw new SecurityException("Apenas o gerente decide solicitações.");
            if (s.status != StatusSolicitacao.PENDENTE) throw new IllegalStateException("Solicitação já decidida.");
            s.status = aprovar ? StatusSolicitacao.APROVADA : StatusSolicitacao.REJEITADA;
            if (!aprovar) return;
            Evento e = evento(s.eventoId);
            switch (s.tipo) {
                case EXCLUIR_EVENTO -> {
                    notificar(e.inscritos.keySet(), "O evento \"" + e.nome + "\" foi excluído.");
                    eventos.remove(e);
                }
                case EXCLUIR_SALA -> e.salas.stream().filter(x -> x.id == s.alvoId).findFirst().ifPresent(sala -> {
                    notificar(sala.inscritos, "A sala \"" + sala.nome + "\" do evento \"" + e.nome + "\" foi excluída.");
                    e.salas.remove(sala);
                });
                case EXCLUIR_PATROCINADOR -> e.patrocinadores.removeIf(p -> p.id == s.alvoId);
            }
        }

        void notificar(Collection<Integer> ids, String msg) {
            for (int id : ids) usuarios.stream().filter(u -> u.id == id).forEach(u -> u.notificacoes.add(msg));
        }

        // ---- Salas temáticas (RF017-RF019) ----
        Sala criarSala(Usuario quem, Evento e, String nome, LocalDateTime ini, LocalDateTime fim, int max, int min,
                       String palestrante, List<String> artigos) {
            exigirGestorDoEvento(quem, e);
            validarPeriodoEVagas(ini, fim, max, min);
            Sala s = new Sala();
            s.nome = nome; s.inicio = ini; s.fim = fim; s.max = max; s.min = min; s.palestrante = palestrante;
            s.artigos.addAll(artigos);
            e.salas.add(s);
            return s;
        }

        Sala sala(Evento e, int id) {
            return e.salas.stream().filter(s -> s.id == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Sala não encontrada."));
        }

        // ---- Inscrições (RF020-RF021) ----
        void inscrever(Usuario u, Evento e) {
            if (!eventosVisiveis(u).contains(e)) throw new SecurityException("Evento privado: acesso apenas por convite.");
            if (e.inscritos.containsKey(u.id)) throw new IllegalStateException("Você já está inscrito.");
            if (e.inscritos.size() >= e.max) throw new IllegalStateException("Evento sem vagas.");
            e.inscritos.put(u.id, false);
        }

        void adicionarInscricao(Usuario gerente, Usuario alvo, Evento e) { // RF020.1
            if (gerente.perfil != Perfil.GERENTE) throw new SecurityException("Apenas o gerente adiciona usuários a eventos.");
            if (e.inscritos.containsKey(alvo.id)) throw new IllegalStateException("Usuário já inscrito.");
            if (e.inscritos.size() >= e.max) throw new IllegalStateException("Evento sem vagas.");
            e.inscritos.put(alvo.id, false);
        }

        void cancelarInscricao(Usuario u, Evento e) {
            if (e.inscritos.remove(u.id) == null) throw new IllegalStateException("Você não está inscrito.");
            e.salas.forEach(s -> { s.inscritos.remove(u.id); s.presentes.remove(u.id); });
        }

        void inscreverSala(Usuario u, Evento e, Sala s) {
            if (!e.inscritos.containsKey(u.id)) throw new IllegalStateException("Inscreva-se primeiro no evento.");
            if (s.inscritos.contains(u.id)) throw new IllegalStateException("Já inscrito nesta sala.");
            if (s.inscritos.size() >= s.max) throw new IllegalStateException("Sala sem vagas.");
            s.inscritos.add(u.id);
        }

        // ---- Presença (RF022-RF024) ----
        void marcarPresencaEvento(Usuario quem, Evento e, Usuario alvo) {
            exigirGestorDoEvento(quem, e);
            if (!e.inscritos.containsKey(alvo.id)) throw new IllegalStateException("Usuário não inscrito no evento.");
            e.inscritos.put(alvo.id, true);
        }

        void marcarPresencaSala(Usuario quem, Evento e, Sala s, Usuario alvo) {
            exigirGestorDoEvento(quem, e);
            if (!s.inscritos.contains(alvo.id)) throw new IllegalStateException("Usuário não inscrito na sala.");
            s.presentes.add(alvo.id);
            long qtd = e.salas.stream().filter(x -> x.presentes.contains(alvo.id)).count();
            if (e.salasParaPresencaAutomatica > 0 && qtd >= e.salasParaPresencaAutomatica) {
                e.inscritos.put(alvo.id, true);
                alvo.notificacoes.add("Presença no evento \"" + e.nome + "\" garantida pelas salas frequentadas.");
            }
        }

        void contestarPresenca(Usuario u, Evento e, int salaId, String texto, String imagem) {
            if (!e.inscritos.containsKey(u.id)) throw new IllegalStateException("Você não está inscrito.");
            if (texto.isBlank() || imagem.isBlank()) throw new IllegalArgumentException("Informe texto e imagem de prova.");
            e.contestacoes.add(new Contestacao(u.id, salaId == 0 ? "evento" : "sala #" + salaId, texto, imagem, salaId));
            e.organizador.notificacoes.add("Contestação de presença de " + u.nome + " no evento \"" + e.nome + "\".");
        }

        // ---- Patrocinadores (RF025-RF028) ----
        Patrocinador adicionarPatrocinador(Usuario quem, Evento e, String nome, String email, String desc) {
            exigirGestorDoEvento(quem, e);
            Patrocinador p = new Patrocinador();
            p.nome = nome; p.email = email; p.descricao = desc;
            e.patrocinadores.add(p);
            return p;
        }

        // ---- Mensagens (RF031) ----
        void enviarMensagem(Usuario quem, Evento e, String assunto, String corpo) {
            exigirGestorDoEvento(quem, e);
            for (int id : e.inscritos.keySet()) {
                Usuario u = usuario(id);
                u.notificacoes.add("[" + e.nome + "] " + assunto + ": " + corpo);
                System.out.println("[E-mail simulado] para " + u.email + " - " + assunto);
            }
        }

        // ---- Fórum (RF032-RF035) ----
        Comentario comentar(Usuario u, String texto) {
            if (texto.isBlank()) throw new IllegalArgumentException("Comentário vazio.");
            Comentario c = new Comentario(); c.autor = u; c.texto = texto; comentarios.add(c); return c;
        }

        Comentario comentario(int id) {
            return comentarios.stream().filter(c -> c.id == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Comentário não encontrado."));
        }

        void apagarComentario(Usuario u, Comentario c) {
            if (c.autor != u && u.perfil != Perfil.GERENTE) throw new SecurityException("Sem permissão.");
            comentarios.remove(c);
        }

        void editarComentario(Usuario u, Comentario c, String novo) {
            if (c.autor != u) throw new SecurityException("Só o autor edita o comentário.");
            c.texto = novo;
        }

        void denunciar(Comentario c) { c.denunciado = true; }

        void confirmarDenuncia(Usuario gerente, Comentario c) {
            if (gerente.perfil != Perfil.GERENTE) throw new SecurityException("Apenas o gerente confirma denúncias.");
            if (!c.denunciado) throw new IllegalStateException("Comentário não foi denunciado.");
            comentarios.remove(c);
        }

        // ---- Certificado e crachá (RF038-RF039) ----
        String gerarCertificado(Usuario u, Evento e) {
            if (!Boolean.TRUE.equals(e.inscritos.get(u.id)))
                throw new IllegalStateException("Certificado disponível apenas com presença confirmada no evento.");
            String codigo = Integer.toHexString(Objects.hash(u.cpf, e.id, e.horas)).toUpperCase();
            return "================ CERTIFICADO ================\n"
                    + "Certificamos que " + u.nome + " (CPF " + u.cpf + ")\n"
                    + "participou do evento \"" + e.nome + "\" com carga horária de " + e.horas + "h.\n"
                    + "Código de verificação: " + codigo + "\n"
                    + "=============================================";
        }

        String gerarCracha(Usuario u, Evento e) {
            if (!e.inscritos.containsKey(u.id)) throw new IllegalStateException("Você não está inscrito.");
            StringBuilder sb = new StringBuilder("---------- CRACHÁ ----------\n");
            sb.append(u.nome).append("\nEvento: ").append(e.nome).append('\n');
            String salas = e.salas.stream().filter(s -> s.inscritos.contains(u.id)).map(s -> s.nome)
                    .collect(Collectors.joining(", "));
            if (!salas.isEmpty()) sb.append("Salas: ").append(salas).append('\n');
            if (!u.infoCracha.isBlank()) sb.append(u.infoCracha).append('\n');
            return sb.append("----------------------------").toString();
        }
    }

    // ===================== Interface de console =====================
    static final Scanner in = new Scanner(System.in);
    static final Plataforma app = new Plataforma();

    static String lerTexto(String p) { System.out.print(p + ": "); return in.nextLine().trim(); }

    static int lerInt(String p) {
        while (true) {
            try { return Integer.parseInt(lerTexto(p)); }
            catch (NumberFormatException ex) { System.out.println("Digite um número inteiro."); }
        }
    }

    static LocalDateTime lerDataHora(String p) {
        while (true) {
            try { return LocalDateTime.parse(lerTexto(p + " (dd/MM/yyyy HH:mm)"), FMT); }
            catch (DateTimeParseException ex) { System.out.println("Formato inválido."); }
        }
    }

    static LocalDate lerData(String p) {
        while (true) {
            try { return LocalDate.parse(lerTexto(p + " (dd/MM/yyyy)"), FMT_DATA); }
            catch (DateTimeParseException ex) { System.out.println("Formato inválido."); }
        }
    }

    static <T> void listar(String titulo, Collection<T> itens) {
        System.out.println("--- " + titulo + " ---");
        if (itens.isEmpty()) System.out.println("(vazio)");
        itens.forEach(i -> System.out.println(i));
    }

    public static void main(String[] args) {
        System.out.println("=== SigEvento - Gerenciamento de Eventos ===");
        while (true) {
            System.out.println("\n1) Entrar  2) Cadastrar-se  0) Sair");
            switch (lerTexto("Opção")) {
                case "1" -> entrar();
                case "2" -> cadastrar();
                case "0" -> { System.out.println("Até logo!"); return; }
                default -> System.out.println("Opção inválida.");
            }
        }
    }

    static void cadastrar() {
        try {
            String cpf = lerTexto("CPF (11 dígitos)");
            String nome = lerTexto("Nome");
            String email = lerTexto("E-mail");
            String senha = lerTexto("Senha (mín. 6)");
            LocalDate nasc = lerData("Data de nascimento");
            Perfil perfil = lerTexto("Perfil: 1) Participante 2) Organizador").equals("2")
                    ? Perfil.ORGANIZADOR : Perfil.PARTICIPANTE;
            app.cadastrarUsuario(cpf, nome, email, senha, nasc, perfil);
            System.out.println("Cadastro realizado!");
        } catch (RuntimeException ex) { System.out.println("Erro: " + ex.getMessage()); }
    }

    static void entrar() {
        Optional<Usuario> u = app.autenticar(lerTexto("E-mail"), lerTexto("Senha"));
        if (u.isEmpty()) { System.out.println("Credenciais inválidas."); return; }
        menuUsuario(u.get());
    }

    static void menuUsuario(Usuario u) {
        System.out.println("\nBem-vindo(a), " + u.nome + " [" + u.perfil + "]");
        if (!u.notificacoes.isEmpty()) System.out.println("Você tem " + u.notificacoes.size() + " notificação(ões).");
        while (true) {
            System.out.println("\n--- MENU ---");
            System.out.println("1) Meus dados  2) Alterar dados  3) Excluir minha conta  4) Agenda de eventos");
            System.out.println("5) Inscrever-me em evento  6) Cancelar inscrição  7) Salas do evento / inscrição em sala");
            System.out.println("8) Responder formulário  9) Fórum  10) Certificado  11) Crachá");
            System.out.println("12) Contestar presença  13) Notificações");
            if (Plataforma.gestor(u)) {
                System.out.println("20) Criar evento  21) Alterar evento  22) Excluir evento  23) Convidar participante");
                System.out.println("24) Criar sala  25) Excluir sala  26) Marcar presença  27) Presença automática");
                System.out.println("28) Formulário (perguntas)  29) Patrocinadores  30) Participantes do evento");
                System.out.println("31) Mensagem aos participantes  32) Locais  33) Contestações  34) Buscar usuário");
            }
            if (u.perfil == Perfil.GERENTE) {
                System.out.println("40) Solicitações pendentes  41) Moderar fórum  42) Gerenciar usuários");
            }
            System.out.println("0) Sair");
            String op = lerTexto("Opção");
            if (op.equals("0")) return;
            try {
                if (!executar(u, op)) return; // false = conta excluída
            } catch (SecurityException | IllegalArgumentException | IllegalStateException ex) {
                System.out.println("Erro: " + ex.getMessage());
            }
        }
    }

    /** Retorna false se o usuário deve sair do menu (ex.: excluiu a própria conta). */
    static boolean executar(Usuario u, String op) {
        boolean gestor = Plataforma.gestor(u), gerente = u.perfil == Perfil.GERENTE;
        if ((op.startsWith("2") && op.length() == 2 && Integer.parseInt(op) >= 20 && !gestor)
                || (op.startsWith("4") && op.length() == 2 && !gerente && !op.equals("4"))) {
            System.out.println("Sem permissão."); return true;
        }
        switch (op) {
            case "1" -> System.out.println(u + (u.infoCracha.isBlank() ? "" : "\nInfo crachá: " + u.infoCracha));
            case "2" -> alterarDados(u);
            case "3" -> {
                if (lerTexto("Confirma exclusão? (s/n)").equalsIgnoreCase("s")) {
                    app.excluirUsuario(u, u); System.out.println("Conta excluída."); return false;
                }
            }
            case "4" -> {
                listar("Eventos", app.eventosVisiveis(u));
                System.out.println("(Meus eventos: " + app.eventosVisiveis(u).stream()
                        .filter(e -> e.inscritos.containsKey(u.id)).map(e -> "#" + e.id).collect(Collectors.joining(", ")) + ")");
            }
            case "5" -> {
                app.inscrever(u, app.eventoVisivel(u, lerInt("ID do evento")));
                System.out.println("Inscrição realizada!");
            }
            case "6" -> { app.cancelarInscricao(u, app.evento(lerInt("ID do evento"))); System.out.println("Inscrição cancelada."); }
            case "7" -> {
                Evento e = app.eventoVisivel(u, lerInt("ID do evento"));
                listar("Salas", e.salas);
                if (!e.salas.isEmpty() && lerTexto("Inscrever-se em alguma sala? (s/n)").equalsIgnoreCase("s"))
                    { app.inscreverSala(u, e, app.sala(e, lerInt("ID da sala"))); System.out.println("Inscrito na sala!"); }
            }
            case "8" -> responderFormulario(u);
            case "9" -> forum(u);
            case "10" -> System.out.println(app.gerarCertificado(u, app.evento(lerInt("ID do evento"))));
            case "11" -> crachaMenu(u);
            case "12" -> {
                Evento e = app.evento(lerInt("ID do evento"));
                int sala = lerInt("ID da sala (0 = evento principal)");
                app.contestarPresenca(u, e, sala, lerTexto("Justificativa"), lerTexto("Caminho/URL da imagem de prova"));
                System.out.println("Contestação enviada ao organizador.");
            }
            case "13" -> { listar("Notificações", u.notificacoes); u.notificacoes.clear(); }
            case "20" -> criarEvento(u);
            case "21" -> alterarEvento(u);
            case "22" -> {
                Evento e = app.evento(lerInt("ID do evento"));
                app.solicitarExclusao(u, TipoSolicitacao.EXCLUIR_EVENTO, e, e.id);
                System.out.println(gerente ? "Evento excluído." : "Solicitação enviada ao gerente.");
            }
            case "23" -> app.convidar(u, app.evento(lerInt("ID do evento")), lerTexto("E-mail do convidado"));
            case "24" -> criarSala(u);
            case "25" -> {
                Evento e = app.evento(lerInt("ID do evento"));
                app.solicitarExclusao(u, TipoSolicitacao.EXCLUIR_SALA, e, lerInt("ID da sala"));
                System.out.println(gerente ? "Sala excluída." : "Solicitação enviada ao gerente.");
            }
            case "26" -> marcarPresenca(u);
            case "27" -> {
                Evento e = app.evento(lerInt("ID do evento"));
                app.exigirGestorDoEvento(u, e);
                e.salasParaPresencaAutomatica = lerInt("Nº de salas que garantem presença (0 = desligar)");
                System.out.println("Configuração salva.");
            }
            case "28" -> menuFormulario(u);
            case "29" -> menuPatrocinadores(u);
            case "30" -> {
                Evento e = app.evento(lerInt("ID do evento"));
                app.exigirGestorDoEvento(u, e);
                String filtro = lerTexto("Filtro por nome (enter = todos)").toLowerCase();
                e.inscritos.forEach((id, pres) -> {
                    Usuario p = app.usuario(id);
                    if (p.nome.toLowerCase().contains(filtro))
                        System.out.println(p.nome + " | " + p.email + " | " + (pres ? "presente" : "ausente"));
                });
            }
            case "31" -> app.enviarMensagem(u, app.evento(lerInt("ID do evento")), lerTexto("Assunto"), lerTexto("Mensagem"));
            case "32" -> menuLocais();
            case "33" -> contestacoes(u);
            case "34" -> listar("Resultados", app.buscarUsuarios(u, lerTexto("Nome, CPF, e-mail ou idade")));
            case "40" -> solicitacoes(u);
            case "41" -> moderarForum(u);
            case "42" -> gerenciarUsuarios(u);
            default -> System.out.println("Opção inválida.");
        }
        return true;
    }

    static void alterarDados(Usuario u) {
        String n = lerTexto("Novo nome (enter = manter)");
        if (!n.isBlank()) u.nome = n;
        String s = lerTexto("Nova senha (enter = manter)");
        if (!s.isBlank()) { if (s.length() < 6) throw new IllegalArgumentException("Senha curta."); u.senha = s; }
        System.out.println("Dados atualizados.");
    }

    static void criarEvento(Usuario u) {
        listar("Locais", app.locais);
        if (app.locais.isEmpty()) { System.out.println("Cadastre um local antes (opção 32)."); return; }
        String nome = lerTexto("Nome");
        LocalDateTime ini = lerDataHora("Início"), fim = lerDataHora("Fim");
        int max = lerInt("Máximo de inscrições"), min = lerInt("Mínimo de inscrições"), horas = lerInt("Carga horária (h)");
        TipoEvento tipo = lerTexto("Tipo: 1) Público 2) Privado").equals("2") ? TipoEvento.PRIVADO : TipoEvento.PUBLICO;
        Evento e = app.criarEvento(u, nome, ini, fim, max, min, horas, tipo, app.local(lerInt("ID do local")));
        System.out.println("Evento criado: #" + e.id);
    }

    static void alterarEvento(Usuario u) {
        Evento e = app.evento(lerInt("ID do evento"));
        app.exigirGestorDoEvento(u, e);
        String n = lerTexto("Nome [" + e.nome + "] (enter = manter)");
        if (!n.isBlank()) e.nome = n;
        if (lerTexto("Alterar datas? (s/n)").equalsIgnoreCase("s")) {
            LocalDateTime ini = lerDataHora("Início"), fim = lerDataHora("Fim");
            app.validarPeriodoEVagas(ini, fim, e.max, e.min);
            e.inicio = ini; e.fim = fim;
        }
        if (lerTexto("Alterar vagas? (s/n)").equalsIgnoreCase("s")) {
            int max = lerInt("Máximo"), min = lerInt("Mínimo");
            app.validarPeriodoEVagas(e.inicio, e.fim, max, min);
            if (max < e.inscritos.size()) throw new IllegalArgumentException("Máximo menor que o nº de inscritos.");
            e.max = max; e.min = min;
        }
        if (lerTexto("Alterar local? (s/n)").equalsIgnoreCase("s")) { listar("Locais", app.locais); e.local = app.local(lerInt("ID do local")); }
        System.out.println("Evento atualizado.");
    }

    static void criarSala(Usuario u) {
        Evento e = app.evento(lerInt("ID do evento"));
        String nome = lerTexto("Nome da sala");
        LocalDateTime ini = lerDataHora("Início"), fim = lerDataHora("Fim");
        int max = lerInt("Máximo"), min = lerInt("Mínimo");
        String palestrante = lerTexto("Palestrante");
        String art = lerTexto("Artigos (separados por ;)");
        List<String> artigos = art.isBlank() ? List.of() : Arrays.stream(art.split(";")).map(String::trim).toList();
        Sala s = app.criarSala(u, e, nome, ini, fim, max, min, palestrante, artigos);
        System.out.println("Sala criada: #" + s.id);
    }

    static void marcarPresenca(Usuario u) {
        Evento e = app.evento(lerInt("ID do evento"));
        Usuario alvo = app.usuario(lerInt("ID do participante"));
        int salaId = lerInt("ID da sala (0 = evento principal)");
        if (salaId == 0) app.marcarPresencaEvento(u, e, alvo);
        else app.marcarPresencaSala(u, e, app.sala(e, salaId), alvo);
        System.out.println("Presença registrada.");
    }

    static void menuFormulario(Usuario u) {
        Evento e = app.evento(lerInt("ID do evento"));
        app.exigirGestorDoEvento(u, e);
        System.out.println("Formulário: " + e.nomeFormulario);
        listar("Perguntas", e.questoes);
        switch (lerTexto("1) Inserir  2) Alterar  3) Excluir  4) Renomear formulário  0) Voltar")) {
            case "1" -> { Questao q = new Questao(); q.texto = lerTexto("Pergunta"); e.questoes.add(q); }
            case "2" -> {
                int id = lerInt("ID da pergunta");
                e.questoes.stream().filter(q -> q.id == id).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Pergunta não encontrada.")).texto = lerTexto("Novo texto");
            }
            case "3" -> { int id = lerInt("ID da pergunta"); e.questoes.removeIf(q -> q.id == id); }
            case "4" -> e.nomeFormulario = lerTexto("Novo nome");
            default -> { }
        }
    }

    static void responderFormulario(Usuario u) {
        Evento e = app.eventoVisivel(u, lerInt("ID do evento"));
        if (!e.inscritos.containsKey(u.id)) throw new IllegalStateException("Inscreva-se para responder.");
        if (e.questoes.isEmpty()) { System.out.println("Formulário sem perguntas."); return; }
        Map<Integer, String> resp = new LinkedHashMap<>();
        System.out.println(e.nomeFormulario);
        for (Questao q : e.questoes) resp.put(q.id, lerTexto(q.texto));
        e.respostas.put(u.id, resp);
        System.out.println("Respostas registradas.");
    }

    static void menuPatrocinadores(Usuario u) {
        Evento e = app.evento(lerInt("ID do evento"));
        app.exigirGestorDoEvento(u, e);
        String filtro = lerTexto("Filtrar listagem por nome (enter = todos)").toLowerCase();
        listar("Patrocinadores", e.patrocinadores.stream().filter(p -> p.nome.toLowerCase().contains(filtro)).toList());
        switch (lerTexto("1) Inserir  2) Alterar  3) Excluir  0) Voltar")) {
            case "1" -> app.adicionarPatrocinador(u, e, lerTexto("Nome"), lerTexto("E-mail"), lerTexto("Descrição"));
            case "2" -> {
                int id = lerInt("ID do patrocinador");
                Patrocinador p = e.patrocinadores.stream().filter(x -> x.id == id).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Patrocinador não encontrado."));
                p.nome = lerTexto("Nome"); p.email = lerTexto("E-mail"); p.descricao = lerTexto("Descrição");
            }
            case "3" -> {
                app.solicitarExclusao(u, TipoSolicitacao.EXCLUIR_PATROCINADOR, e, lerInt("ID do patrocinador"));
                System.out.println(u.perfil == Perfil.GERENTE ? "Patrocinador excluído." : "Solicitação enviada ao gerente.");
            }
            default -> { }
        }
    }

    static void menuLocais() {
        listar("Locais", app.locais);
        switch (lerTexto("1) Inserir  2) Alterar  0) Voltar")) {
            case "1" -> app.inserirLocal(lerTexto("Nome do local"), lerTexto("Endereço"));
            case "2" -> { Local l = app.local(lerInt("ID do local")); l.nome = lerTexto("Nome"); l.endereco = lerTexto("Endereço"); }
            default -> { }
        }
    }

    static void contestacoes(Usuario u) {
        Evento e = app.evento(lerInt("ID do evento"));
        app.exigirGestorDoEvento(u, e);
        if (e.contestacoes.isEmpty()) { System.out.println("Sem contestações."); return; }
        for (int i = 0; i < e.contestacoes.size(); i++) {
            Contestacao c = e.contestacoes.get(i);
            System.out.printf("%d) %s | %s | \"%s\" | prova: %s%n", i, app.usuario(c.usuarioId()).nome, c.alvo(), c.texto(), c.imagem());
        }
        String r = lerTexto("Índice para aprovar (enter = nenhum)");
        if (r.isBlank()) return;
        Contestacao c = e.contestacoes.remove(Integer.parseInt(r));
        Usuario p = app.usuario(c.usuarioId());
        if (c.salaId() == 0) app.marcarPresencaEvento(u, e, p);
        else { Sala s = app.sala(e, c.salaId()); s.inscritos.add(p.id); app.marcarPresencaSala(u, e, s, p); }
        p.notificacoes.add("Sua contestação de presença no evento \"" + e.nome + "\" foi aceita.");
        System.out.println("Presença confirmada.");
    }

    static void forum(Usuario u) {
        listar("Fórum", app.comentarios);
        switch (lerTexto("1) Comentar  2) Editar  3) Apagar  4) Denunciar  0) Voltar")) {
            case "1" -> app.comentar(u, lerTexto("Comentário"));
            case "2" -> app.editarComentario(u, app.comentario(lerInt("ID")), lerTexto("Novo texto"));
            case "3" -> app.apagarComentario(u, app.comentario(lerInt("ID")));
            case "4" -> { app.denunciar(app.comentario(lerInt("ID"))); System.out.println("Denúncia enviada ao gerente."); }
            default -> { }
        }
    }

    static void crachaMenu(Usuario u) {
        if (lerTexto("Adicionar/alterar informações do crachá? (s/n)").equalsIgnoreCase("s"))
            u.infoCracha = lerTexto("Informações");
        System.out.println(app.gerarCracha(u, app.evento(lerInt("ID do evento"))));
    }

    static void solicitacoes(Usuario g) {
        List<Solicitacao> pend = app.solicitacoes.stream().filter(s -> s.status == StatusSolicitacao.PENDENTE).toList();
        listar("Solicitações pendentes", pend);
        if (pend.isEmpty()) return;
        int id = lerInt("ID da solicitação (0 = voltar)");
        if (id == 0) return;
        Solicitacao s = pend.stream().filter(x -> x.id == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Solicitação não encontrada."));
        app.decidir(g, s, lerTexto("Aprovar? (s/n)").equalsIgnoreCase("s"));
        System.out.println("Solicitação " + s.status + ".");
    }

    static void moderarForum(Usuario g) {
        listar("Comentários denunciados", app.comentarios.stream().filter(c -> c.denunciado).toList());
        switch (lerTexto("1) Confirmar denúncia  2) Apagar qualquer comentário  0) Voltar")) {
            case "1" -> app.confirmarDenuncia(g, app.comentario(lerInt("ID")));
            case "2" -> app.apagarComentario(g, app.comentario(lerInt("ID")));
            default -> { }
        }
    }

    static void gerenciarUsuarios(Usuario g) {
        listar("Usuários", app.usuarios);
        switch (lerTexto("1) Alterar usuário  2) Excluir usuário  3) Inscrever usuário em evento  0) Voltar")) {
            case "1" -> {
                Usuario a = app.usuario(lerInt("ID do usuário"));
                String n = lerTexto("Novo nome (enter = manter)");
                if (!n.isBlank()) a.nome = n;
                String em = lerTexto("Novo e-mail (enter = manter)");
                if (!em.isBlank()) a.email = em;
            }
            case "2" -> app.excluirUsuario(g, app.usuario(lerInt("ID do usuário")));
            case "3" -> app.adicionarInscricao(g, app.usuario(lerInt("ID do usuário")), app.evento(lerInt("ID do evento")));
            default -> { }
        }
    }
}
