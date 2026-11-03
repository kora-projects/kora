package main

import (
	"crypto/hmac"
	"crypto/pbkdf2"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"flag"
	"fmt"
	"strings"

	"github.com/jackc/pgx/v5/pgproto3"
)

// SCRAM-SHA-256 is the default authentication of Postgres, so the driver loads its SCRAM classes in production.
// The client checks the server signature, which needs the password: -pg-password has to match the application config.

var pgPassword = flag.String("pg-password", "postgres", "password of SCRAM-SHA-256 authentication, empty to trust everyone")

const scramIterations = 4096

func pgScram(backend *pgproto3.Backend) error {
	backend.Send(&pgproto3.AuthenticationSASL{AuthMechanisms: []string{"SCRAM-SHA-256"}})
	if err := backend.Flush(); err != nil {
		return err
	}
	if err := backend.SetAuthType(pgproto3.AuthTypeSASL); err != nil {
		return err
	}
	msg, err := backend.Receive()
	if err != nil {
		return err
	}
	initial, ok := msg.(*pgproto3.SASLInitialResponse)
	if !ok {
		return fmt.Errorf("expected SASLInitialResponse, got %T", msg)
	}
	// client-first-message is gs2-header "n,," followed by client-first-message-bare "n=user,r=nonce"
	clientFirst := string(initial.Data)
	parts := strings.SplitN(clientFirst, ",", 3)
	if len(parts) != 3 {
		return fmt.Errorf("malformed client-first-message %q", clientFirst)
	}
	clientFirstBare := parts[2]
	clientNonce := scramAttr(clientFirstBare, "r")

	salt := make([]byte, 16)
	serverNonce := make([]byte, 18)
	_, _ = rand.Read(salt)
	_, _ = rand.Read(serverNonce)
	nonce := clientNonce + base64.StdEncoding.EncodeToString(serverNonce)
	serverFirst := fmt.Sprintf("r=%s,s=%s,i=%d", nonce, base64.StdEncoding.EncodeToString(salt), scramIterations)
	backend.Send(&pgproto3.AuthenticationSASLContinue{Data: []byte(serverFirst)})
	if err := backend.Flush(); err != nil {
		return err
	}
	if err := backend.SetAuthType(pgproto3.AuthTypeSASLContinue); err != nil {
		return err
	}
	msg, err = backend.Receive()
	if err != nil {
		return err
	}
	response, ok := msg.(*pgproto3.SASLResponse)
	if !ok {
		return fmt.Errorf("expected SASLResponse, got %T", msg)
	}
	clientFinal := string(response.Data)
	clientFinalWithoutProof := clientFinal[:strings.LastIndex(clientFinal, ",p=")]

	salted, err := pbkdf2.Key(sha256.New, *pgPassword, salt, scramIterations, sha256.Size)
	if err != nil {
		return err
	}
	serverKey := scramHmac(salted, "Server Key")
	authMessage := clientFirstBare + "," + serverFirst + "," + clientFinalWithoutProof
	signature := scramHmac(serverKey, authMessage)
	backend.Send(&pgproto3.AuthenticationSASLFinal{Data: []byte("v=" + base64.StdEncoding.EncodeToString(signature))})
	return nil
}

func scramHmac(key []byte, message string) []byte {
	mac := hmac.New(sha256.New, key)
	mac.Write([]byte(message))
	return mac.Sum(nil)
}

func scramAttr(message, name string) string {
	for _, attr := range strings.Split(message, ",") {
		if strings.HasPrefix(attr, name+"=") {
			return attr[len(name)+1:]
		}
	}
	return ""
}
