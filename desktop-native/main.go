package main

import (
	"context"
	_ "embed"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"runtime"
	"strings"
	"syscall"
	"time"

	"aegis-wallet-native/pkg/crypto"
	"aegis-wallet-native/pkg/network"
	"aegis-wallet-native/pkg/ui"
	"aegis-wallet-native/pkg/vault"
)

//go:embed assets/aegis_logo.png
var logoPNG []byte

//go:embed assets/bip39_english.txt
var bip39Raw string

func openBrowser(url string) {
	var cmd *exec.Cmd
	switch runtime.GOOS {
	case "windows":
		cmd = exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	case "darwin":
		cmd = exec.Command("open", url)
	default:
		cmd = exec.Command("xdg-open", url)
	}
	_ = cmd.Start()
}

func main() {
	addr := flag.String("addr", "127.0.0.1:8787", "Local HTTP listen address")
	dataDir := flag.String("data-dir", "", "Optional custom directory for encrypted wallet state")
	modeFlag := flag.String("mode", "hot", "Initial wallet mode: hot or cold")
	noBrowser := flag.Bool("no-browser", false, "Do not automatically launch the system browser")
	showVersion := flag.Bool("version", false, "Print version and exit")
	flag.Parse()

	if *showVersion {
		fmt.Printf("Aegis Crypto Wallet Native Desktop v%s (%s/%s)\n", ui.AppVersion, runtime.GOOS, runtime.GOARCH)
		return
	}

	if err := crypto.LoadBIP39Wordlist(bip39Raw); err != nil {
		log.Fatalf("fatal: failed to load embedded BIP-39 wordlist: %v", err)
	}

	statePath, err := vault.DefaultStatePath(*dataDir)
	if err != nil {
		log.Fatalf("fatal: unable to prepare wallet state directory: %v", err)
	}

	initialMode := vault.ModeHotWallet
	if strings.EqualFold(strings.TrimSpace(*modeFlag), "cold") {
		initialMode = vault.ModeColdVault
	}

	mgr, err := vault.OpenOrCreate(statePath, initialMode)
	if err != nil {
		log.Fatalf("fatal: unable to initialize wallet vault: %v", err)
	}

	httpClient := &http.Client{Timeout: 16 * time.Second}
	btcAPI := network.NewBitcoinClient(httpClient)
	solRPC := network.NewSolanaRPCClient(httpClient)
	rampAPI := network.NewRampClient(httpClient)

	srv := ui.NewServer(mgr, btcAPI, solRPC, rampAPI, logoPNG)
	httpSrv := &http.Server{
		Addr:              *addr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	url := "http://" + *addr
	st := mgr.PublicState()
	log.Printf("Aegis Crypto Wallet Native v%s (%s/%s) — Mode: %s", ui.AppVersion, runtime.GOOS, runtime.GOARCH, st.Mode)
	log.Printf("BTC Mainnet (BIP-84):  %s", st.BTCAddress)
	log.Printf("SOL Mainnet (SLIP-10): %s", st.SOLAddress)
	log.Printf("Listening at %s (State: %s)", url, statePath)

	if !*noBrowser {
		go func() {
			time.Sleep(400 * time.Millisecond)
			openBrowser(url)
		}()
	}

	stopCh := make(chan os.Signal, 1)
	signal.Notify(stopCh, os.Interrupt, syscall.SIGTERM)
	go func() {
		<-stopCh
		log.Println("Shutting down Aegis Native Wallet...")
		ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
		defer cancel()
		_ = httpSrv.Shutdown(ctx)
	}()

	if err := httpSrv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
		log.Fatalf("server failed: %v", err)
	}
}
