package maze;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;

/**
 * Starts the web server. Run it from the project folder (the one that
 * contains the "public" folder):
 *
 *     java -cp out maze.Main          (port 8080)
 *     java -cp out maze.Main 9090     (another port)
 */
public class Main {

    private static final int DEFAULT_PORT = 8080;

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                port = -1;
            }
            if (port < 1024 || port > 65535) {
                System.err.println("Please give a port number between 1024 and 65535, for example: 8080");
                System.exit(1);
            }
        }

        Path publicDir = Paths.get("public");
        if (!Files.isDirectory(publicDir)) {
            System.err.println("Cannot find the 'public' folder in: " + Paths.get("").toAbsolutePath());
            System.err.println("Start the program from the MazeExplorer project folder.");
            System.exit(1);
        }

        try {
            // Listen on this computer only (127.0.0.1): nobody else on the network can connect.
            HttpServer server = HttpServer.create(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            new MazeController(publicDir).register(server);
            server.setExecutor(Executors.newFixedThreadPool(4)); // handle a few requests at once
            server.start();

            System.out.println("Maze Explorer is running.");
            System.out.println("Open this address in your browser:  http://localhost:" + port);
            System.out.println("Press Ctrl+C to stop the server.");
        } catch (BindException e) {
            System.err.println("Port " + port + " is already in use. Close the other program, "
                    + "or start with another port, for example: run.bat 9090");
            System.exit(1);
        } catch (IOException e) {
            System.err.println("Could not start the server: " + e.getMessage());
            System.exit(1);
        }
    }
}
