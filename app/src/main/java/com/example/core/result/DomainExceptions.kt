package com.example.core.result

open class DomainValidationException(message: String) : IllegalArgumentException(message)

class UnconfirmedOperationException(message: String) : IllegalStateException(message)

class PreviewIntegrityMismatchException(message: String) : SecurityException(message)

class InvalidInstallmentBreakdownException(message: String) : DomainValidationException(message)

class InvalidAccountingRuleException(message: String) : DomainValidationException(message)

class InvalidAllocationException(message: String) : DomainValidationException(message)

class LedgerValidationException(message: String) : DomainValidationException(message)
