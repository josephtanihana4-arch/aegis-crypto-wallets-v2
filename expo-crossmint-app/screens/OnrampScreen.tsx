import React, { useEffect, useMemo, useState } from "react";
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Platform,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from "react-native";
import * as SecureStore from "expo-secure-store";
import {
  CrossmintCheckoutProvider,
  CrossmintEmbeddedCheckout,
  CrossmintProvider,
  useCrossmintCheckout,
} from "@crossmint/client-sdk-react-native-ui";
import {
  CROSSMINT_CHAINS,
  PRODUCTION_CHAIN_KEYS,
  SECURE_STORE_KEYS,
  STAGING_CHAIN_KEYS,
  detectEnvironmentFromClientKey,
  getDefaultClientApiKey,
  getDefaultOrderApiUrl,
  type CrossmintChainKey,
} from "../config/crossmint";

interface ActiveOrder {
  orderId: string;
  clientSecret: string;
  chain: CrossmintChainKey;
  amount: string;
  email: string;
  walletAddress: string;
}

interface AllowedMethodsState {
  googlePay: boolean;
  applePay: boolean;
  card: boolean;
}

interface CheckoutStatusBannerProps {
  onClose: () => void;
}

/**
 * Monitors real Crossmint checkout order status and payment.failureReason.
 * Per Crossmint Google Pay docs, Google Pay sheets close as soon as the user
 * authorizes and declines can arrive asynchronously via order.payment.failureReason.
 */
function CheckoutStatusBanner({ onClose }: CheckoutStatusBannerProps) {
  const { order } = useCrossmintCheckout();
  const phase = order?.phase;
  const paymentStatus = order?.payment?.status;
  const failureReason =
    order?.payment && "failureReason" in order.payment
      ? (order.payment as { failureReason?: { message?: string; code?: string } }).failureReason
      : undefined;

  if (!phase && !paymentStatus && !failureReason) {
    return null;
  }

  const isCompleted = phase === "completed" || paymentStatus === "completed";
  const isFailed = Boolean(failureReason) || String(paymentStatus) === "failed";

  return (
    <View
      style={[
        styles.statusBanner,
        isCompleted && styles.statusBannerSuccess,
        isFailed && styles.statusBannerError,
      ]}
    >
      <Text style={styles.statusBannerTitle}>
        {isCompleted
          ? "Order Completed — USDC Delivered"
          : isFailed
          ? "Payment Failed"
          : `Order Status: ${phase ?? paymentStatus}`}
      </Text>
      {failureReason ? (
        <Text style={styles.statusBannerBody}>
          {failureReason.message || failureReason.code || "The payment was declined."}
        </Text>
      ) : null}
      {isCompleted ? (
        <TouchableOpacity style={styles.doneButton} onPress={onClose}>
          <Text style={styles.doneButtonText}>Start Another Purchase</Text>
        </TouchableOpacity>
      ) : null}
    </View>
  );
}

export default function OnrampScreen() {
  const [clientApiKey, setClientApiKey] = useState<string>(getDefaultClientApiKey());
  const [apiUrl, setApiUrl] = useState<string>(getDefaultOrderApiUrl());
  const [showConfig, setShowConfig] = useState<boolean>(!getDefaultClientApiKey());

  const environment = useMemo(
    () => detectEnvironmentFromClientKey(clientApiKey),
    [clientApiKey]
  );

  const availableChains =
    environment === "production" ? PRODUCTION_CHAIN_KEYS : STAGING_CHAIN_KEYS;

  const [chain, setChain] = useState<CrossmintChainKey>(
    environment === "production" ? "solanaMainnet" : "solanaDevnet"
  );
  const [email, setEmail] = useState<string>("");
  const [walletAddress, setWalletAddress] = useState<string>("");
  const [amount, setAmount] = useState<string>("10");
  const [allowedMethods, setAllowedMethods] = useState<AllowedMethodsState>({
    googlePay: true,
    applePay: true,
    card: true,
  });

  const [order, setOrder] = useState<ActiveOrder | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [savedNotice, setSavedNotice] = useState<string | null>(null);

  useEffect(() => {
    let mounted = true;
    (async () => {
      if (Platform.OS === "web") {
        return;
      }
      try {
        const [storedKey, storedUrl] = await Promise.all([
          SecureStore.getItemAsync(SECURE_STORE_KEYS.CLIENT_API_KEY),
          SecureStore.getItemAsync(SECURE_STORE_KEYS.ORDER_API_URL),
        ]);
        if (!mounted) return;
        if (storedKey && !getDefaultClientApiKey()) {
          setClientApiKey(storedKey);
          setShowConfig(false);
        }
        if (storedUrl && !process.env.EXPO_PUBLIC_CROSSMINT_API_URL) {
          setApiUrl(storedUrl);
        }
      } catch {
        // SecureStore unavailable on unsupported environments; keep in-memory state.
      }
    })();
    return () => {
      mounted = false;
    };
  }, []);

  useEffect(() => {
    if (!availableChains.includes(chain)) {
      setChain(availableChains[0]);
    }
  }, [availableChains, chain]);

  const activeChainConfig = CROSSMINT_CHAINS[chain];

  async function handleSaveConfig() {
    setSavedNotice(null);
    const trimmedKey = clientApiKey.trim();
    const trimmedUrl = apiUrl.trim().replace(/\/+$/, "");
    setClientApiKey(trimmedKey);
    setApiUrl(trimmedUrl);
    if (Platform.OS !== "web") {
      try {
        if (trimmedKey) {
          await SecureStore.setItemAsync(SECURE_STORE_KEYS.CLIENT_API_KEY, trimmedKey);
        }
        if (trimmedUrl) {
          await SecureStore.setItemAsync(SECURE_STORE_KEYS.ORDER_API_URL, trimmedUrl);
        }
      } catch {
        // Ignore SecureStore persistence failures on non-keystore environments.
      }
    }
    setSavedNotice("Configuration saved locally via Expo SecureStore.");
    if (trimmedKey) {
      setShowConfig(false);
    }
  }

  async function handleCreateOrder() {
    setErrorMessage(null);

    const trimmedKey = clientApiKey.trim();
    const trimmedUrl = apiUrl.trim().replace(/\/+$/, "");
    const trimmedEmail = email.trim();
    const trimmedWallet = walletAddress.trim();
    const trimmedAmount = amount.trim();

    if (!trimmedKey) {
      setShowConfig(true);
      setErrorMessage(
        "Crossmint Client-Side API Key is required (ck_staging_... or ck_production_...)."
      );
      return;
    }
    if (!trimmedUrl) {
      setShowConfig(true);
      setErrorMessage("Backend Order API URL is required (e.g., https://your-api.example.com).");
      return;
    }
    if (!trimmedEmail || !trimmedEmail.includes("@")) {
      setErrorMessage("Enter a valid receipt email address.");
      return;
    }
    if (!trimmedWallet) {
      setErrorMessage(`Enter a recipient ${activeChainConfig.label} wallet address.`);
      return;
    }
    if (!trimmedAmount || Number.isNaN(Number(trimmedAmount)) || Number(trimmedAmount) <= 0) {
      setErrorMessage("Enter a valid USD purchase amount greater than 0.");
      return;
    }
    if (!allowedMethods.googlePay && !allowedMethods.applePay && !allowedMethods.card) {
      setErrorMessage("Enable at least one payment method (Google Pay, Apple Pay, or Card).");
      return;
    }

    setIsLoading(true);
    try {
      const response = await fetch(`${trimmedUrl}/api/create-order`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          walletAddress: trimmedWallet,
          receiptEmail: trimmedEmail,
          amount: trimmedAmount,
          chain,
          tokenLocator: activeChainConfig.usdcTokenLocator,
          environment,
        }),
      });

      const payload = await response.json().catch(() => null);
      if (!response.ok) {
        const detail =
          payload?.message ||
          payload?.error ||
          `HTTP ${response.status} from ${trimmedUrl}/api/create-order`;
        throw new Error(detail);
      }

      const orderId: string | undefined = payload?.order?.orderId ?? payload?.orderId;
      const clientSecret: string | undefined = payload?.clientSecret;
      if (!orderId || !clientSecret) {
        throw new Error(
          "Order API response is missing order.orderId or clientSecret. Verify your Crossmint server endpoint."
        );
      }

      setOrder({
        orderId,
        clientSecret,
        chain,
        amount: trimmedAmount,
        email: trimmedEmail,
        walletAddress: trimmedWallet,
      });
    } catch (err) {
      const message =
        err instanceof Error ? err.message : "Failed to create Crossmint order.";
      setErrorMessage(message);
    } finally {
      setIsLoading(false);
    }
  }

  if (order != null) {
    return (
      <CrossmintProvider apiKey={clientApiKey.trim()}>
        <CrossmintCheckoutProvider>
          <View style={styles.checkoutWrapper}>
            <View style={styles.checkoutHeader}>
              <View>
                <Text style={styles.checkoutTitle}>Crossmint Checkout</Text>
                <Text style={styles.checkoutSubtitle}>
                  ${order.amount} USD → USDC ({CROSSMINT_CHAINS[order.chain].label})
                </Text>
              </View>
              <TouchableOpacity
                style={styles.backButton}
                onPress={() => setOrder(null)}
              >
                <Text style={styles.backButtonText}>Back</Text>
              </TouchableOpacity>
            </View>

            <CheckoutStatusBanner onClose={() => setOrder(null)} />

            <View style={styles.checkoutWebViewContainer}>
              <CrossmintEmbeddedCheckout
                orderId={order.orderId}
                clientSecret={order.clientSecret}
                payment={{
                  receiptEmail: order.email,
                  crypto: { enabled: false },
                  fiat: {
                    enabled: true,
                    allowedMethods: {
                      card: allowedMethods.card,
                      applePay: allowedMethods.applePay,
                      googlePay: allowedMethods.googlePay,
                    },
                  },
                  defaultMethod: "fiat",
                }}
              />
            </View>
          </View>
        </CrossmintCheckoutProvider>
      </CrossmintProvider>
    );
  }

  return (
    <KeyboardAvoidingView
      style={styles.flex}
      behavior={Platform.OS === "ios" ? "padding" : "height"}
    >
      <ScrollView
        style={styles.scroll}
        contentContainerStyle={styles.scrollContent}
        keyboardShouldPersistTaps="handled"
      >
        <View style={styles.headerRow}>
          <View style={styles.headerTextBlock}>
            <Text style={styles.brandBadge}>AEGIS × CROSSMINT ONRAMP</Text>
            <Text style={styles.title}>Buy USDC with Google Pay</Text>
            <Text style={styles.subtitle}>
              Native Android Google Pay, Apple Pay, and Card embedded checkout powered by{" "}
              @crossmint/client-sdk-react-native-ui.
            </Text>
          </View>
          <TouchableOpacity
            style={styles.configToggle}
            onPress={() => setShowConfig((prev) => !prev)}
          >
            <Text style={styles.configToggleText}>
              {showConfig ? "Hide Keys" : "API Keys"}
            </Text>
          </TouchableOpacity>
        </View>

        <View style={styles.envRow}>
          <View
            style={[
              styles.envPill,
              environment === "production" ? styles.envPillProd : styles.envPillStaging,
            ]}
          >
            <Text style={styles.envPillText}>
              {environment === "production" ? "PRODUCTION" : "STAGING"}
            </Text>
          </View>
          <View style={styles.gpayPill}>
            <Text style={styles.gpayPillText}>
              Android Google Pay Plugin: ENABLED
            </Text>
          </View>
        </View>

        {showConfig ? (
          <View style={styles.card}>
            <Text style={styles.cardTitle}>Crossmint SDK Configuration</Text>
            <Text style={styles.helperText}>
              Keys are read from EXPO_PUBLIC_CROSSMINT_CLIENT_SIDE_API_KEY and
              EXPO_PUBLIC_CROSSMINT_API_URL, or stored securely on-device via Expo SecureStore.
            </Text>

            <Text style={styles.label}>Crossmint Client-Side API Key</Text>
            <TextInput
              style={[styles.input, styles.monoInput]}
              value={clientApiKey}
              onChangeText={setClientApiKey}
              placeholder="ck_staging_... or ck_production_..."
              placeholderTextColor="#64748B"
              autoCapitalize="none"
              autoCorrect={false}
            />

            <Text style={[styles.label, styles.fieldSpacer]}>
              Order Backend URL (POST /api/create-order)
            </Text>
            <TextInput
              style={[styles.input, styles.monoInput]}
              value={apiUrl}
              onChangeText={setApiUrl}
              placeholder="http://10.0.2.2:3000 or https://your-backend.com"
              placeholderTextColor="#64748B"
              autoCapitalize="none"
              autoCorrect={false}
              keyboardType="url"
            />

            <TouchableOpacity style={styles.secondaryButton} onPress={handleSaveConfig}>
              <Text style={styles.secondaryButtonText}>Save Configuration</Text>
            </TouchableOpacity>
            {savedNotice ? <Text style={styles.successText}>{savedNotice}</Text> : null}
          </View>
        ) : null}

        <View style={styles.card}>
          <Text style={styles.cardTitle}>1. Select Network & USDC Token</Text>
          <View style={styles.chainRow}>
            {availableChains.map((key) => {
              const item = CROSSMINT_CHAINS[key];
              const active = chain === key;
              return (
                <TouchableOpacity
                  key={key}
                  style={[
                    styles.chainButton,
                    active && {
                      backgroundColor: item.accentColor,
                      borderColor: item.accentColor,
                    },
                  ]}
                  onPress={() => setChain(key)}
                >
                  <Text
                    style={[
                      styles.chainButtonText,
                      active && styles.chainButtonTextActive,
                    ]}
                  >
                    {item.shortLabel}
                  </Text>
                </TouchableOpacity>
              );
            })}
          </View>
          <Text style={styles.locatorText} numberOfLines={1} ellipsizeMode="middle">
            Locator: {activeChainConfig.usdcTokenLocator}
          </Text>

          <Text style={[styles.label, styles.fieldSpacer]}>Receipt Email</Text>
          <TextInput
            style={styles.input}
            value={email}
            onChangeText={setEmail}
            placeholder="buyer@example.com"
            placeholderTextColor="#64748B"
            keyboardType="email-address"
            autoCapitalize="none"
            autoCorrect={false}
          />

          <Text style={[styles.label, styles.fieldSpacer]}>
            Recipient {activeChainConfig.label} Wallet Address
          </Text>
          <TextInput
            style={[styles.input, styles.monoInput]}
            value={walletAddress}
            onChangeText={setWalletAddress}
            placeholder={activeChainConfig.placeholderAddress}
            placeholderTextColor="#64748B"
            autoCapitalize="none"
            autoCorrect={false}
          />

          <Text style={[styles.label, styles.fieldSpacer]}>Amount (USD)</Text>
          <TextInput
            style={styles.input}
            value={amount}
            onChangeText={setAmount}
            placeholder="10"
            placeholderTextColor="#64748B"
            keyboardType="decimal-pad"
          />
        </View>

        <View style={styles.card}>
          <Text style={styles.cardTitle}>2. Embedded Checkout Payment Methods</Text>
          <View style={styles.switchRow}>
            <View style={styles.switchTextCol}>
              <Text style={styles.switchLabel}>Google Pay</Text>
              <Text style={styles.switchHint}>
                Native Google Wallet payment sheet (requires enableGooglePay: true rebuild)
              </Text>
            </View>
            <Switch
              value={allowedMethods.googlePay}
              onValueChange={(value) =>
                setAllowedMethods((prev) => ({ ...prev, googlePay: value }))
              }
              trackColor={{ false: "#334155", true: "#22C55E" }}
            />
          </View>

          <View style={styles.switchRow}>
            <View style={styles.switchTextCol}>
              <Text style={styles.switchLabel}>Apple Pay</Text>
              <Text style={styles.switchHint}>
                Native iOS Apple Wallet sheet on physical iOS 17+ devices
              </Text>
            </View>
            <Switch
              value={allowedMethods.applePay}
              onValueChange={(value) =>
                setAllowedMethods((prev) => ({ ...prev, applePay: value }))
              }
              trackColor={{ false: "#334155", true: "#38BDF8" }}
            />
          </View>

          <View style={[styles.switchRow, styles.switchRowLast]}>
            <View style={styles.switchTextCol}>
              <Text style={styles.switchLabel}>Credit / Debit Card</Text>
              <Text style={styles.switchHint}>
                Visa, Mastercard, Amex with progressive KYC inside WebView
              </Text>
            </View>
            <Switch
              value={allowedMethods.card}
              onValueChange={(value) =>
                setAllowedMethods((prev) => ({ ...prev, card: value }))
              }
              trackColor={{ false: "#334155", true: "#6366F1" }}
            />
          </View>
        </View>

        {errorMessage ? (
          <View style={styles.errorBox}>
            <Text style={styles.errorTitle}>Order Error</Text>
            <Text style={styles.errorBody}>{errorMessage}</Text>
          </View>
        ) : null}

        <TouchableOpacity
          style={[styles.primaryButton, isLoading && styles.primaryButtonDisabled]}
          onPress={handleCreateOrder}
          disabled={isLoading}
        >
          {isLoading ? (
            <ActivityIndicator color="#FFFFFF" />
          ) : (
            <Text style={styles.primaryButtonText}>Continue to Google Pay Checkout</Text>
          )}
        </TouchableOpacity>
      </ScrollView>
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  flex: {
    flex: 1,
    backgroundColor: "#0B1120",
  },
  scroll: {
    flex: 1,
  },
  scrollContent: {
    padding: 20,
    paddingBottom: 40,
  },
  headerRow: {
    flexDirection: "row",
    justifyContent: "space-between",
    alignItems: "flex-start",
    gap: 12,
    marginBottom: 14,
  },
  headerTextBlock: {
    flex: 1,
  },
  brandBadge: {
    color: "#38BDF8",
    fontSize: 11,
    fontWeight: "700",
    letterSpacing: 1.2,
    marginBottom: 4,
  },
  title: {
    color: "#F8FAFC",
    fontSize: 24,
    fontWeight: "700",
    marginBottom: 6,
  },
  subtitle: {
    color: "#94A3B8",
    fontSize: 13,
    lineHeight: 18,
  },
  configToggle: {
    backgroundColor: "#1E293B",
    borderWidth: 1,
    borderColor: "#334155",
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 8,
  },
  configToggleText: {
    color: "#E2E8F0",
    fontSize: 12,
    fontWeight: "600",
  },
  envRow: {
    flexDirection: "row",
    flexWrap: "wrap",
    gap: 8,
    marginBottom: 16,
  },
  envPill: {
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: 999,
  },
  envPillStaging: {
    backgroundColor: "#1E3A8A",
  },
  envPillProd: {
    backgroundColor: "#14532D",
  },
  envPillText: {
    color: "#F8FAFC",
    fontSize: 11,
    fontWeight: "700",
  },
  gpayPill: {
    backgroundColor: "#064E3B",
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: 999,
  },
  gpayPillText: {
    color: "#6EE7B7",
    fontSize: 11,
    fontWeight: "600",
  },
  card: {
    backgroundColor: "#111827",
    borderWidth: 1,
    borderColor: "#1F2937",
    borderRadius: 14,
    padding: 16,
    marginBottom: 16,
  },
  cardTitle: {
    color: "#F8FAFC",
    fontSize: 15,
    fontWeight: "700",
    marginBottom: 10,
  },
  helperText: {
    color: "#94A3B8",
    fontSize: 12,
    lineHeight: 17,
    marginBottom: 12,
  },
  label: {
    color: "#CBD5E1",
    fontSize: 13,
    fontWeight: "600",
    marginBottom: 6,
  },
  fieldSpacer: {
    marginTop: 14,
  },
  input: {
    backgroundColor: "#0F172A",
    borderWidth: 1,
    borderColor: "#334155",
    borderRadius: 10,
    paddingHorizontal: 12,
    paddingVertical: 11,
    color: "#F8FAFC",
    fontSize: 14,
  },
  monoInput: {
    fontFamily: Platform.OS === "ios" ? "Menlo" : "monospace",
    fontSize: 12,
  },
  chainRow: {
    flexDirection: "row",
    gap: 8,
  },
  chainButton: {
    flex: 1,
    paddingVertical: 10,
    paddingHorizontal: 8,
    borderRadius: 10,
    borderWidth: 1,
    borderColor: "#334155",
    backgroundColor: "#0F172A",
    alignItems: "center",
  },
  chainButtonText: {
    color: "#CBD5E1",
    fontSize: 12,
    fontWeight: "600",
  },
  chainButtonTextActive: {
    color: "#FFFFFF",
  },
  locatorText: {
    color: "#64748B",
    fontSize: 11,
    marginTop: 8,
    fontFamily: Platform.OS === "ios" ? "Menlo" : "monospace",
  },
  switchRow: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    paddingVertical: 10,
    borderBottomWidth: 1,
    borderBottomColor: "#1F2937",
    gap: 12,
  },
  switchRowLast: {
    borderBottomWidth: 0,
    paddingBottom: 2,
  },
  switchTextCol: {
    flex: 1,
  },
  switchLabel: {
    color: "#F8FAFC",
    fontSize: 14,
    fontWeight: "600",
  },
  switchHint: {
    color: "#94A3B8",
    fontSize: 12,
    marginTop: 2,
  },
  primaryButton: {
    backgroundColor: "#2563EB",
    borderRadius: 12,
    paddingVertical: 15,
    alignItems: "center",
  },
  primaryButtonDisabled: {
    opacity: 0.6,
  },
  primaryButtonText: {
    color: "#FFFFFF",
    fontSize: 15,
    fontWeight: "700",
  },
  secondaryButton: {
    backgroundColor: "#1E293B",
    borderWidth: 1,
    borderColor: "#38BDF8",
    borderRadius: 10,
    paddingVertical: 11,
    alignItems: "center",
    marginTop: 14,
  },
  secondaryButtonText: {
    color: "#38BDF8",
    fontSize: 13,
    fontWeight: "700",
  },
  successText: {
    color: "#4ADE80",
    fontSize: 12,
    marginTop: 8,
  },
  errorBox: {
    backgroundColor: "#450A0A",
    borderWidth: 1,
    borderColor: "#DC2626",
    borderRadius: 12,
    padding: 14,
    marginBottom: 14,
  },
  errorTitle: {
    color: "#FCA5A5",
    fontSize: 13,
    fontWeight: "700",
    marginBottom: 4,
  },
  errorBody: {
    color: "#FECACA",
    fontSize: 12,
    lineHeight: 17,
  },
  checkoutWrapper: {
    flex: 1,
    backgroundColor: "#0B1120",
  },
  checkoutHeader: {
    flexDirection: "row",
    justifyContent: "space-between",
    alignItems: "center",
    paddingHorizontal: 16,
    paddingVertical: 12,
    borderBottomWidth: 1,
    borderBottomColor: "#1F2937",
  },
  checkoutTitle: {
    color: "#F8FAFC",
    fontSize: 16,
    fontWeight: "700",
  },
  checkoutSubtitle: {
    color: "#94A3B8",
    fontSize: 12,
    marginTop: 2,
  },
  backButton: {
    backgroundColor: "#1E293B",
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 8,
  },
  backButtonText: {
    color: "#E2E8F0",
    fontSize: 13,
    fontWeight: "600",
  },
  checkoutWebViewContainer: {
    flex: 1,
    backgroundColor: "#FFFFFF",
  },
  statusBanner: {
    backgroundColor: "#1E293B",
    paddingHorizontal: 16,
    paddingVertical: 12,
    borderBottomWidth: 1,
    borderBottomColor: "#334155",
  },
  statusBannerSuccess: {
    backgroundColor: "#064E3B",
    borderBottomColor: "#10B981",
  },
  statusBannerError: {
    backgroundColor: "#7F1D1D",
    borderBottomColor: "#EF4444",
  },
  statusBannerTitle: {
    color: "#F8FAFC",
    fontSize: 14,
    fontWeight: "700",
  },
  statusBannerBody: {
    color: "#FDE2E2",
    fontSize: 12,
    marginTop: 4,
  },
  doneButton: {
    marginTop: 10,
    alignSelf: "flex-start",
    backgroundColor: "#10B981",
    paddingHorizontal: 12,
    paddingVertical: 7,
    borderRadius: 8,
  },
  doneButtonText: {
    color: "#052E16",
    fontSize: 12,
    fontWeight: "700",
  },
});
